package com.abhinavxt.debforge.ui.media

import com.abhinavxt.debforge.data.youtube.decodeEntities
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.playback.AudioLists
import com.abhinavxt.debforge.data.playback.AudioListsState
import com.abhinavxt.debforge.data.playback.ListKind
import com.abhinavxt.debforge.data.playback.Playlist
import com.abhinavxt.debforge.data.playback.PlaylistEntry
import com.abhinavxt.debforge.download.youtube.EnqueueResult
import com.abhinavxt.debforge.download.youtube.YouTubeEnqueuer
import com.abhinavxt.debforge.player.EnqueueOutcome
import com.abhinavxt.debforge.player.QueueSource
import com.abhinavxt.debforge.player.VideoPlaylist
import com.abhinavxt.debforge.player.audioTrackFor
import com.abhinavxt.debforge.player.audioTracksFor
import com.abhinavxt.debforge.player.firstPlayable
import com.abhinavxt.debforge.player.queueOrder
import com.abhinavxt.debforge.player.queuedFor
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.FileKind
import com.abhinavxt.debforge.domain.SortOrder
import com.abhinavxt.debforge.domain.kindOf
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.download.DownloadController
import com.abhinavxt.debforge.download.DownloadProgressTracker
import com.abhinavxt.debforge.download.ZipExtractor
import com.abhinavxt.debforge.player.AudioPlayer
import com.abhinavxt.debforge.player.LocalPlayback
import com.abhinavxt.debforge.ui.browse.PlayRequest
import com.abhinavxt.debforge.ui.components.releaseLabels
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject

/** In-progress downloads for the banner: [percent] is overall (bytes done of bytes known). */
data class ActiveSummary(val count: Int, val percent: Int)

data class MediaUiState(
    /** Filtered and sorted, per segment. */
    val shown: Map<FileKind, List<DownloadEntity>> = emptyMap(),
    val totalCount: Int = 0,
    val query: String = "",
    val sort: SortOrder = SortOrder.DATE_DESC,
    val kind: FileKind = FileKind.Video,
    val selected: Set<String> = emptySet(),
    val active: ActiveSummary? = null,
    /** Audio segment: null = all, "fav", a browse pick, a smart list or a playlist id. */
    val audioList: String? = null,
    /** Favourites, YouTube metadata and the audio playlists only; video playlists are in [videoLists]. */
    val lists: AudioListsState = AudioListsState(),
    /** Number of audio tracks matching the search, before the list pick (what the tab badge shows). */
    val audioTotal: Int = 0,
    /** False until Room has emitted the first time, so the screen does not flash its empty message. */
    val loaded: Boolean = true,
    /** A playlist of the current segment is open: its rows, downloads and YouTube items in playlist order. Null otherwise. */
    val playlistRows: List<PlaylistRow>? = null,
    /** The open playlist's YouTube items that "Download all" would queue. */
    val ytToDownload: List<PlaylistEntry.YouTube> = emptyList(),
    /** Folders / Artists / Albums pick of the current segment, no group open: the group list. Null otherwise. */
    val groups: List<AudioGroup>? = null,
    /** A group is open: its header info (name, marker). Its tracks are in [shown]. */
    val openGroup: AudioGroup? = null,
    /** The automatic playlists that have tracks; the others are hidden. */
    val smartLists: List<String> = emptyList(),
    /** Videos segment: null = all, [BROWSE_FOLDERS], or a video playlist id. */
    val videoList: String? = null,
    val videoLists: List<Playlist> = emptyList(),
    /** The open video folder holds one playlist: a tap plays on through [shown], in that order. */
    val playlistFolder: Boolean = false,
    /** [playlistFolder] and no sort picked since it was opened: [shown] is in playlist order, not in [sort]. */
    val inPlaylistOrder: Boolean = false,
    /** Like [audioTotal], for videos. */
    val videoTotal: Int = 0
) {
    /** Tab badge count: it ignores the list pick. */
    fun count(k: FileKind): Int = shown[k].orEmpty().size.let {
        when (k) {
            FileKind.Audio -> maxOf(it, audioTotal)
            FileKind.Video -> maxOf(it, videoTotal)
            FileKind.File -> it
        }
    }
    val current: List<DownloadEntity> get() = shown[kind].orEmpty()
    /** The current segment's list pick. */
    val list: String? get() = when (kind) {
        FileKind.Audio -> audioList
        FileKind.Video -> videoList
        FileKind.File -> null
    }
    /** The current segment's playlists. */
    val playlists: List<Playlist> get() = when (kind) {
        FileKind.Audio -> lists.playlists
        FileKind.Video -> videoLists
        FileKind.File -> emptyList()
    }
}

/** Why a tap on a file did nothing. */
enum class MediaMessage { FILE_MISSING, STREAM_FAILED, DOWNLOAD_ALL_FAILED, DOWNLOAD_ALL_ALREADY, QUEUE_ADDED, QUEUE_ALREADY, NEEDS_STORAGE }

/** Where "Play as audio" starts for a downloaded video: its saved watch position, or the beginning when unwatched or finished. */
internal fun playAsAudioStartMs(saved: com.abhinavxt.debforge.data.playback.PlaybackEntity?): Long =
    if (saved == null || saved.finished) 0L else saved.positionMs.coerceAtLeast(0L)

/** The selection restricted to rows that are still on screen, so the count always matches what an action touches. */
internal fun pruneSelection(selected: Set<String>, visibleIds: Collection<String>): Set<String> =
    if (selected.isEmpty()) selected else selected.intersect(visibleIds.toSet())

/**
 * Rows for a list pick: null = all, else that playlist of [kind] in its own order (unknown id = all).
 * Audio also has "fav" (favourites in row order) and the smart lists.
 */
internal fun audioListView(
    rows: List<DownloadEntity>, lists: AudioListsState, pick: String?, plays: Map<String, Int> = emptyMap(), kind: ListKind = ListKind.AUDIO
): List<DownloadEntity> {
    if (pick == null) return rows
    if (kind == ListKind.AUDIO) {
        smartList(rows, pick, plays)?.let { return it }
        if (pick == "fav") return rows.filter { it.id in lists.favourites }
    }
    val playlist = lists.playlists.firstOrNull { it.id == pick && it.kind == kind } ?: return rows
    val byId = rows.associateBy { it.id }
    return playlist.trackIds.mapNotNull { byId[it] }
}

const val SMART_MOST = "smart:most"
const val SMART_RECENT = "smart:recent"
const val SMART_NEVER = "smart:never"
internal val SMART_LISTS = listOf(SMART_MOST, SMART_RECENT, SMART_NEVER)
internal const val SMART_MOST_LIMIT = 50
internal const val SMART_RECENT_LIMIT = 100
internal const val SMART_NEVER_LIMIT = 100

/**
 * The automatic playlists over downloaded audio [rows]; null when [pick] is not one. [plays] is play count per item id (history).
 * Most played: played at least once, most first (ties keep row order). Recently added: newest first by createdAt (when it was queued or imported; no completion time is stored).
 * Never played: no history row, newest first.
 */
internal fun smartList(rows: List<DownloadEntity>, pick: String, plays: Map<String, Int>): List<DownloadEntity>? = when (pick) {
    SMART_MOST -> rows.filter { (plays[it.id] ?: 0) > 0 }.sortedByDescending { plays[it.id] }.take(SMART_MOST_LIMIT)
    SMART_RECENT -> rows.sortedByDescending { it.createdAt }.take(SMART_RECENT_LIMIT)
    SMART_NEVER -> rows.filter { it.id !in plays }.sortedByDescending { it.createdAt }.take(SMART_NEVER_LIMIT)
    else -> null
}

internal const val BROWSE_FOLDERS = "folders"
internal const val BROWSE_ARTISTS = "artists"
internal const val BROWSE_ALBUMS = "albums"

/** The browse mode a reserved audioList id stands for; null for All, Favourites and playlist ids. */
internal fun browseModeOf(pick: String?): BrowseMode? = when (pick) {
    BROWSE_FOLDERS -> BrowseMode.FOLDERS
    BROWSE_ARTISTS -> BrowseMode.ARTISTS
    BROWSE_ALBUMS -> BrowseMode.ALBUMS
    else -> null
}

/** What a browse pick shows: [groups] (list) or [open] with its [tracks] (query applied). */
internal class BrowseView(val groups: List<AudioGroup>?, val open: AudioGroup?, val tracks: List<DownloadEntity>)

/**
 * [rows] is every row of the segment in its sort. Null when [pick] is not a browse pick.
 * An [openKey] that no longer exists (group emptied) falls back to the group list.
 */
internal fun browseView(rows: List<DownloadEntity>, pick: String?, openKey: String?, root: String, query: String): BrowseView? {
    val mode = browseModeOf(pick) ?: return null
    if (openKey != null) {
        val open = groupsOf(rows, mode, root).firstOrNull { it.key == openKey }
        if (open != null) return BrowseView(null, open, tracksOf(rows, mode, openKey, root, query))
    }
    return BrowseView(groupsOf(rows, mode, root, query), null, emptyList())
}

/**
 * Whether a folder's [rows] are one playlist's videos: the numbered ones share one album. A video without a number
 * may carry that album or none; anything else makes it a mixed folder.
 */
internal fun isPlaylistFolder(rows: List<DownloadEntity>): Boolean {
    val album = rows.firstOrNull { it.trackNo != null }?.album?.takeIf { it.isNotBlank() } ?: return false
    return rows.all { it.album == album || (it.trackNo == null && it.album.isNullOrBlank()) }
}

/** A playlist folder's [tracks]: in playlist order (unnumbered last) unless the user picked a sort in it. */
internal fun playlistFolderOrder(tracks: List<DownloadEntity>, userSorted: Boolean): List<DownloadEntity> =
    if (userSorted) tracks else tracks.sortedBy { it.trackNo ?: Int.MAX_VALUE }

/** Name shown for a download: its title (YouTube) or the cleaned release name. */
fun DownloadEntity.displayTitle(): String =
    title?.takeIf { it.isNotBlank() }?.let { decodeEntities(it) } ?: releaseLabels(filename).title

@HiltViewModel
class MediaViewModel @Inject constructor(
    private val dao: DownloadDao,
    progress: DownloadProgressTracker,
    private val controller: DownloadController,
    private val localPlayback: LocalPlayback,
    private val audioPlayer: AudioPlayer,
    private val settings: SettingsStore,
    @ApplicationContext private val context: android.content.Context,
    private val videoHandoff: com.abhinavxt.debforge.player.VideoHandoff,
    private val ytEnqueuer: YouTubeEnqueuer,
    private val audioLists: AudioLists,
    private val tagEditor: com.abhinavxt.debforge.download.TagEditor,
    private val localImporter: com.abhinavxt.debforge.download.LocalImporter,
    private val playbackPositions: com.abhinavxt.debforge.data.playback.PlaybackPositions,
    history: com.abhinavxt.debforge.data.history.PlayHistory,
    private val videoSession: com.abhinavxt.debforge.player.session.VideoSession,
    private val videoPlaylist: VideoPlaylist
) : ViewModel() {

    /** The video currently open in the player, if any (never deleted from under it). */
    fun openVideoId(): String? = videoSession.identity?.itemId?.takeIf { it.isNotBlank() }


    /** [openGroup] belongs to [kind]'s segment (switching closes it). Audio and video sorts are in Settings; [fileSort] is not kept. */
    private data class Ui(
        val queries: Map<FileKind, String> = emptyMap(), val fileSort: SortOrder = SortOrder.DATE_DESC, val kind: FileKind = FileKind.Video,
        val selected: Set<String> = emptySet(), val audioList: String? = null, val videoList: String? = null, val openGroup: String? = null,
        /** A sort was picked inside the open group: it beats playlist order until the group is left. */
        val folderSorted: Boolean = false
    ) {
        val query get() = queries[kind].orEmpty()
        fun pick(k: FileKind) = when (k) {
            FileKind.Audio -> audioList
            FileKind.Video -> videoList
            FileKind.File -> null
        }
    }

    init {
        // Pick up files added to the folder since the last scan (at most every 30 s).
        viewModelScope.launch { localImporter.scanIfStale() }
    }

    private val _refreshing = MutableStateFlow(false)
    /** A pull-to-refresh (or the menu's Refresh) scan is running. */
    val refreshing: StateFlow<Boolean> = _refreshing

    fun refresh() {
        if (!_refreshing.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val started = android.os.SystemClock.elapsedRealtime()
                localImporter.scan()
                // A quick scan would flash the indicator unseen; keep it up briefly.
                val left = 600L - (android.os.SystemClock.elapsedRealtime() - started)
                if (left > 0) kotlinx.coroutines.delay(left)
            } finally { _refreshing.value = false }
        }
    }

    private val ui = MutableStateFlow(Ui())

    /** [ui] with each segment's sort. */
    private val sortedUi = combine(ui, settings.mediaSortAudioFlow, settings.mediaSortVideoFlow) { u, audio, video ->
        u to mapOf(FileKind.Audio to audio, FileKind.Video to video, FileKind.File to u.fileSort)
    }

    /** Settings: DebForge's player, or the "open with" chooser. */
    val useInternalPlayer: StateFlow<Boolean> = settings.internalPlayerFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Saved watch position per download id: local playback saves under the DownloadEntity id (LocalPlayback.toLocalItem). */
    /** Null until Room has emitted the first time. */
    val watch: StateFlow<Map<String, com.abhinavxt.debforge.data.playback.PlaybackEntity>?> = playbackPositions.all
        .map { list -> list.associateBy { it.itemId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _playRequests = Channel<PlayRequest>(Channel.BUFFERED)
    val playRequests = _playRequests.receiveAsFlow()

    private val _messages = Channel<MediaMessage>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    private val activeSummary = combine(dao.observeAll(), progress.progress) { all, live ->
        val running = all.filter { it.state == DownloadState.DOWNLOADING || it.state == DownloadState.QUEUED }
        val total = running.sumOf { it.filesize }
        val done = running.sumOf { live[it.id]?.bytesDownloaded ?: it.bytesDownloaded }
        running.size.takeIf { it > 0 }?.let { ActiveSummary(it, if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0) }
    }.distinctUntilChanged()

    /** A completed row with its title worked out once; progress ticks on other rows re-emit equal lists and are dropped. */
    private class Row(val entity: DownloadEntity, val kind: FileKind, val title: String) {
        val titleLower = title.lowercase()
    }

    /** Every YouTube download of any state, for the "Download all" selection. */
    private val ytDownloads = dao.observeAll()
        .map { all -> youTubeDownloadStates(all) }
        .distinctUntilChanged()

    private val completed = dao.observeCompleted().distinctUntilChanged()
        .map { rows -> rows.map { Row(it, kindOf(it.filename), it.displayTitle()) } }

    /** Every audio history id with its count (0 = played, not yet counted); position writes during playback do not change it. */
    private val audioPlays = history.observe()
        .map { rows -> rows.filter { it.kind == com.abhinavxt.debforge.data.history.HistoryKind.AUDIO }.associate { it.itemId to it.playCount } }
        .distinctUntilChanged()

    private val listsAndRoot = combine(audioLists.state, settings.downloadDirFlow, audioPlays) { l, r, p -> Triple(l, r, p) }

    val state: StateFlow<MediaUiState> = combine(completed, sortedUi, activeSummary, listsAndRoot, ytDownloads) { rows, (u, sorts), active, (lists, root, plays), ytDl ->
        val byKind = rows.groupBy { it.kind }
        fun sorted(kind: FileKind, list: List<Row>) = list.sortedWith(comparator(sorts.getValue(kind))).map { it.entity }
        val shown = FileKind.entries.associateWith { kind ->
            val q = u.queries[kind].orEmpty().trim()
            sorted(kind, byKind[kind].orEmpty()
                .filter { q.isEmpty() || it.title.contains(q, true) || it.entity.filename.contains(q, true) || it.entity.artist?.contains(q, true) == true })
        }
        // Browse picks group every row of the segment (not only the matching ones): a folder or artist name can match the query.
        val browses = listOf(FileKind.Audio, FileKind.Video).mapNotNull { kind ->
            val pick = u.pick(kind)
            // Videos browse by folder only.
            if (kind == FileKind.Video && pick != BROWSE_FOLDERS) return@mapNotNull null
            browseModeOf(pick)?.let {
                val all = sorted(kind, byKind[kind].orEmpty())
                browseView(all, pick, u.openGroup.takeIf { u.kind == kind }, root, u.queries[kind].orEmpty())?.let { view -> kind to view }
            }
        }.toMap()
        val browse = browses[u.kind]
        // The open group emptied: forget it, so it doesn't reopen by itself when files with that key return.
        if (browse != null && u.openGroup != null && browse.open == null) {
            ui.update { if (it.openGroup == u.openGroup) it.copy(openGroup = null) else it }
        }
        // The root holds loose files too, so it is never taken for a playlist.
        val playlistFolder = u.kind == FileKind.Video &&
            browse?.open?.let { it.marker == null && isPlaylistFolder(it.tracks) } == true
        val view = shown.toMutableMap().also { m ->
            for (kind in listOf(FileKind.Audio, FileKind.Video)) {
                val inBrowse = browses[kind]
                if (inBrowse != null) m[kind] = if (kind == FileKind.Video && playlistFolder) playlistFolderOrder(inBrowse.tracks, u.folderSorted) else inBrowse.tracks
                else if (u.pick(kind) != null) m[kind] = audioListView(m[kind].orEmpty(), lists, u.pick(kind), plays, listKindOf(kind))
            }
        }
        val allAudio = byKind[FileKind.Audio].orEmpty().map { it.entity }
        val smart = SMART_LISTS.filter { smartList(allAudio, it, plays).orEmpty().isNotEmpty() }
        val selected = pruneSelection(u.selected, view[u.kind].orEmpty().map { it.id })
        val kindLists = listKindOf(u.kind)
        val typed = u.pick(u.kind)?.let { pick -> lists.typedPlaylists().firstOrNull { it.id == pick && it.kind == kindLists } }
        val playlistRows = typed?.let {
            // A video list counts only a download with video as "downloaded".
            val locals = if (kindLists == ListKind.VIDEO) YouTubeLocals.of(byKind[FileKind.Video].orEmpty().map { r -> r.entity }).let { l -> YouTubeLocals(l.video, l.video) }
            else YouTubeLocals.of(rows.map { r -> r.entity })
            playlistRows(it.entries, shown[u.kind].orEmpty().associateBy { e -> e.id }, lists.ytMeta, locals, u.query)
        }
        val toDownload = typed?.let { youTubeToDownload(it.entries, ytDl) }.orEmpty()
        val (videoLists, audioOnly) = lists.playlists.partition { it.kind == ListKind.VIDEO }
        MediaUiState(
            view, rows.size, u.query, sorts.getValue(u.kind), u.kind, selected, active, u.audioList, lists.copy(playlists = audioOnly),
            shown[FileKind.Audio].orEmpty().size, true, playlistRows, toDownload, browse?.groups, browse?.open, smart,
            u.videoList, videoLists, playlistFolder, playlistFolder && !u.folderSorted, shown[FileKind.Video].orEmpty().size
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MediaUiState(loaded = false))

    /** The kind of playlist a segment shows and creates; Files has none, so it counts as audio. */
    private fun listKindOf(kind: FileKind) = if (kind == FileKind.Video) ListKind.VIDEO else ListKind.AUDIO

    private fun comparator(sort: SortOrder): Comparator<Row> = when (sort) {
        SortOrder.DATE_DESC -> compareByDescending { it.entity.updatedAt }
        SortOrder.DATE_ASC -> compareBy { it.entity.updatedAt }
        SortOrder.NAME_ASC -> compareBy { it.titleLower }
        SortOrder.NAME_DESC -> compareByDescending { it.titleLower }
        SortOrder.SIZE_DESC -> compareByDescending { it.entity.filesize }
        SortOrder.SIZE_ASC -> compareBy { it.entity.filesize }
    }

    fun setQuery(q: String) = ui.update { it.copy(queries = it.queries + (it.kind to q)) }
    /** Sorts the current segment; remembered for Audio and Videos. */
    fun setSort(s: SortOrder) {
        if (ui.value.openGroup != null) ui.update { it.copy(folderSorted = true) }
        when (ui.value.kind) {
            FileKind.Audio -> viewModelScope.launch { settings.setMediaSortAudio(s) }
            FileKind.Video -> viewModelScope.launch { settings.setMediaSortVideo(s) }
            FileKind.File -> ui.update { it.copy(fileSort = s) }
        }
    }
    /** Selection belongs to one segment, so switching drops it. */
    fun setKind(k: FileKind) = ui.update { it.copy(kind = k, selected = emptySet(), openGroup = null, folderSorted = false) }

    /** Changing the chip closes any open group. */
    fun selectAudioList(pick: String?) = ui.update { it.copy(audioList = pick, selected = emptySet(), openGroup = null, folderSorted = false) }
    /** Videos: null, [BROWSE_FOLDERS] or a video playlist id. */
    fun selectVideoList(pick: String?) = ui.update { it.copy(videoList = pick, selected = emptySet(), openGroup = null, folderSorted = false) }
    fun openGroup(key: String) = ui.update { it.copy(openGroup = key, selected = emptySet(), folderSorted = false) }
    fun closeGroup() = ui.update { it.copy(openGroup = null, selected = emptySet(), folderSorted = false) }
    fun toggleFavourite(id: String) { viewModelScope.launch { audioLists.toggleFavourite(id) } }
    /** A new playlist of [kind] (the current segment's by default), holding [addIds]. */
    fun createPlaylist(name: String, addIds: Collection<String> = emptyList(), kind: ListKind = listKindOf(ui.value.kind)) {
        viewModelScope.launch {
            val id = audioLists.create(name, kind)
            if (id.isEmpty()) return@launch
            val ids = idsFor(kind, addIds)
            if (ids.isNotEmpty()) audioLists.add(id, ids)
        }
    }

    /** A video list takes video downloads and YouTube tokens only (the data layer turns `yt:a:` into `yt:v:`). */
    private suspend fun idsFor(kind: ListKind, ids: Collection<String>): Collection<String> =
        if (kind == ListKind.AUDIO) ids
        else ids.filter { PlaylistEntry.isYouTubeToken(it) || dao.getById(it)?.let { e -> kindOf(e.filename) == FileKind.Video } == true }

    private val M3U_MAX_BYTES = 2 * 1024 * 1024

    /** Reads the .m3u at [uri] off the main thread and makes a playlist of the downloaded audio it lists; [done] gets (name, added, notFound), name null when none matched, notFound -1 when the file could not be read (or is over 2 MB). */
    fun importM3u(uri: android.net.Uri, done: (String?, Int, Int) -> Unit) {
        viewModelScope.launch {
            val (name, ids, missing) = withContext(Dispatchers.IO) {
                val cr = context.contentResolver
                val file = cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                    ?: uri.lastPathSegment.orEmpty().substringAfterLast('/').substringAfterLast(':')
                val bytes = runCatching {
                    cr.openInputStream(uri)?.use { ins -> readCapped(ins, M3U_MAX_BYTES) }
                }.getOrNull() ?: return@withContext Triple(file, emptyList<String>(), -1)
                val text = bytes.toString(Charsets.UTF_8)
                val tracks = dao.completed().filter { kindOf(it.filename) == FileKind.Audio && it.finalFilePath != null }
                    .map { it.id to it.finalFilePath!! }
                val (found, miss) = matchM3u(parseM3u(text), tracks)
                Triple(file.substringBeforeLast('.').ifBlank { file }, found, miss)
            }
            if (ids.isEmpty()) return@launch done(null, 0, missing)
            val id = audioLists.create(name)
            audioLists.add(id, ids)
            done(audioLists.snapshot().playlists.firstOrNull { it.id == id }?.name ?: name, ids.size, missing)
        }
    }
    /** All of [ins], or null when it is longer than [max] bytes. */
    private fun readCapped(ins: java.io.InputStream, max: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = ins.read(buf)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > max) return null
            out.write(buf, 0, n)
        }
    }
    /** Appends a downloaded audio file to the end of the play queue (before any autoplay tracks); starts it when nothing is queued. */
    fun addToQueue(e: DownloadEntity) {
        viewModelScope.launch {
            val track = withContext(Dispatchers.IO) { audioTrackFor(context, e) }
            if (track == null) { _messages.send(MediaMessage.FILE_MISSING); return@launch }
            _messages.send(if (audioPlayer.enqueue(track) == EnqueueOutcome.ALREADY_QUEUED) MediaMessage.QUEUE_ALREADY else MediaMessage.QUEUE_ADDED)
        }
    }

    fun renamePlaylist(listId: String, name: String) { viewModelScope.launch { audioLists.rename(listId, name) } }
    fun deletePlaylist(listId: String) {
        viewModelScope.launch { audioLists.delete(listId) }
        ui.update {
            if (it.audioList != listId && it.videoList != listId) it
            else it.copy(audioList = it.audioList.takeIf { p -> p != listId }, videoList = it.videoList.takeIf { p -> p != listId }, selected = emptySet())
        }
    }
    fun addToPlaylist(listId: String, ids: Collection<String>) {
        viewModelScope.launch {
            val list = audioLists.snapshot().playlists.firstOrNull { it.id == listId } ?: return@launch
            val allowed = idsFor(list.kind, ids)
            if (allowed.isNotEmpty()) audioLists.add(listId, allowed)
        }
    }

    /**
     * Moves the row at [from] to where the row at [to] is. Both index [rows], the rows on screen; entries hidden
     * there (file missing, or filtered by a search) keep their place relative to the rest.
     */
    fun moveInPlaylist(listId: String, rows: List<PlaylistRow>, from: Int, to: Int) {
        val moving = rows.getOrNull(from)?.token ?: return
        val target = rows.getOrNull(to)?.token ?: return
        viewModelScope.launch { audioLists.move(listId) { moveIndices(it, moving, target) } }
    }
    fun removeFromPlaylist(listId: String, id: String) { viewModelScope.launch { audioLists.remove(listId, id) } }

    /** Removes one entry from a playlist. Only the playlist changes: no file is touched. */
    fun removeEntry(listId: String, entry: PlaylistEntry) { viewModelScope.launch { audioLists.removeEntry(listId, entry) } }

    /** Plays the open playlist as audio from [startRow]: downloads and YouTube items through one queue. */
    fun playPlaylist(rows: List<PlaylistRow>, startRow: Int) {
        playlistJob?.cancel()
        playlistJob = viewModelScope.launch {
            // Off the main thread: a long playlist of files in a picked folder takes a while to look up.
            val tracks = withContext(Dispatchers.IO) {
                audioTracksFor(context, rows.filterIsInstance<PlaylistRow.Download>().map { it.entity })
            }.associateBy { it.id }
            val (entries, start) = mixedQueueFor(rows, startRow) { tracks[it.id] }
            if (entries.isNotEmpty()) audioPlayer.playMixed(entries, start)
        }
    }

    private var playlistJob: Job? = null

    /** Plays a downloaded video as audio from its saved watch position (or the start). */
    fun playAsAudio(entity: DownloadEntity) {
        viewModelScope.launch {
            val track = videoHandoff.audioTrackForVideo(entity.id, null, entity.displayTitle())
            if (track == null) { _messages.send(MediaMessage.FILE_MISSING); return@launch }
            val saved = watch.value?.get(entity.id) ?: playbackPositions.get(entity.id)
            audioPlayer.playHandoff(track, playAsAudioStartMs(saved), audioPlayer.state.value.speed)
        }
    }

    private var videoJob: Job? = null

    /**
     * Plays a video playlist's [rows] as one queue in the video player, from the row at [start] (-1 with [shuffle]:
     * a random one). A downloaded copy is preferred over a stream. With an external player set, which takes no queue,
     * only that one item is opened.
     */
    fun playVideoPlaylist(rows: List<PlaylistRow>, start: Int, shuffle: Boolean = false) {
        if (rows.isEmpty() || videoJob?.isActive == true) return // double tap
        videoJob = viewModelScope.launch {
            val items = queueSources(rows, audioLists.snapshot().ytMeta)
            val request = if (settings.internalPlayerFlow.first()) videoPlaylist.start(items, start, shuffle)?.request
            else firstPlayable(queueOrder(items.size, start, shuffle, Random.Default).ahead, VideoPlaylist.MAX_SKIPS) {
                videoPlaylist.resolve(queuedFor(items[it]).lazy!!)
            }?.value?.request
            // Opened as is: looking it up again would replace the queue just set.
            if (request != null) _playRequests.send(request)
            else _messages.send(if (items.any { it is QueueSource.YouTube }) MediaMessage.STREAM_FAILED else MediaMessage.FILE_MISSING)
        }
    }

    /** Opens a video-mode item as video: its local video download, else streamed the way the YouTube tab does. */
    fun openVideo(row: PlaylistRow.YouTube) {
        row.videoDownload?.let { play(it); return }
        if (videoJob?.isActive == true) return // double tap
        videoJob = viewModelScope.launch {
            val request = videoHandoff.youTubeVideoRequest(row.videoId)
            if (request != null) _playRequests.send(request) else _messages.send(MediaMessage.STREAM_FAILED)
        }
    }

    private val _bulkRunning = MutableStateFlow(false)
    /** True while a "Download all" batch is being queued. */
    val bulkRunning: StateFlow<Boolean> = _bulkRunning

    private val _bulkQueued = Channel<Int>(Channel.BUFFERED)
    /** How many items a "Download all" actually queued. */
    val bulkQueued = _bulkQueued.receiveAsFlow()

    /** Queues [items] one by one, each in its own mode at the default quality; a failed one is re-queued, as a retry does. */
    fun downloadAll(items: List<PlaylistEntry.YouTube>) {
        if (items.isEmpty() || !_bulkRunning.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                if (!com.abhinavxt.debforge.download.StorageAccess.canWrite(context, settings.downloadDirFlow.first())) {
                    _messages.send(MediaMessage.NEEDS_STORAGE)
                    return@launch
                }
                val existing = youTubeDownloadStates(dao.observeAll().first())
                var queued = 0
                var already = 0
                for (item in items) {
                    val failedId = failedDownloadId(item, existing)
                    if (failedId != null && ytEnqueuer.retryIfFailed(failedId)) { queued++; continue }
                    val result = try {
                        ytEnqueuer.enqueue(com.abhinavxt.debforge.domain.YouTubeLinks.watchUrl(item.videoId), item.enqueueMode())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        EnqueueResult.FAILED
                    }
                    when (result) {
                        EnqueueResult.QUEUED -> queued++
                        EnqueueResult.ALREADY_QUEUED -> already++
                        else -> Unit
                    }
                }
                when (bulkOutcome(queued, already)) {
                    BulkOutcome.QUEUED -> _bulkQueued.send(queued)
                    BulkOutcome.ALREADY -> _messages.send(MediaMessage.DOWNLOAD_ALL_ALREADY)
                    BulkOutcome.FAILED -> _messages.send(MediaMessage.DOWNLOAD_ALL_FAILED)
                }
            } finally {
                _bulkRunning.value = false
            }
        }
    }

    fun toggleSelected(id: String) = ui.update { it.copy(selected = if (id in it.selected) it.selected - id else it.selected + id) }
    fun selectAll() = ui.update { u -> u.copy(selected = state.value.current.map { it.id }.toSet()) }
    fun clearSelection() = ui.update { it.copy(selected = emptySet()) }

    fun play(entity: DownloadEntity) {
        val folder = state.value.takeIf { it.playlistFolder }?.current.orEmpty()
        val at = folder.indexOfFirst { it.id == entity.id }
        viewModelScope.launch {
            // In a playlist folder Next / Previous follow the list on screen, not the names' episode numbers.
            val exists = at >= 0 && withContext(Dispatchers.IO) { entity.finalFilePath?.let { com.abhinavxt.debforge.download.LocalFiles.exists(it) } == true }
            val request = if (exists) videoPlaylist.start(folder.map { QueueSource.Local(it.id, it.displayTitle()) }, at, false, followsAutoplay = true)?.request
            else localPlayback.requestFor(entity)
            if (request != null) _playRequests.send(request) else _messages.send(MediaMessage.FILE_MISSING)
        }
    }

    /** The archive (.zip, .rar, .7z) being extracted (file name, files written so far), or null when none is. */
    private val _extracting = MutableStateFlow<Pair<String, Int>?>(null)
    val extracting: StateFlow<Pair<String, Int>?> = _extracting
    private var extractJob: Job? = null

    fun cancelExtract() { extractJob?.cancel() }

    /** Extracts [e] beside itself. Exactly one of [onDone] / [onFailed](reason) is called, unless cancelled. */
    fun extract(e: DownloadEntity, onDone: (ZipExtractor.Result) -> Unit, onFailed: (ZipExtractor.Failure) -> Unit) {
        val path = e.finalFilePath ?: return
        if (extractJob?.isActive == true) return
        _extracting.value = e.filename to 0
        extractJob = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val job = coroutineContext[Job]!!
                    ZipExtractor.extractArchive(path, { job.ensureActive() }) { n ->
                        _extracting.value = e.filename to n
                    }
                }
                onDone(result)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                onFailed(ZipExtractor.failureOf(t))
            } finally {
                _extracting.value = null
            }
        }
    }

    /** Deletes files from storage; [onFailed] gets how many could not be deleted. */
    fun delete(ids: Collection<String>, onFailed: (Int) -> Unit) {
        viewModelScope.launch {
            val deleted = ids.filter { controller.deleteFromDevice(it) }
            val failed = ids.size - deleted.size
            ui.update { it.copy(selected = it.selected - ids.toSet()) }
            if (deleted.isNotEmpty()) {
                audioPlayer.removeTracks(deleted.toSet())
                audioLists.prune(deleted.toSet())
            }
            if (failed > 0) onFailed(failed)
        }
    }

    /** Saves a tag edit (null = keep) and refreshes the playing queue; [onDone] gets true when the new cover could not be read. */
    fun editTags(ids: List<String>, title: String?, artist: String?, album: String?, albumArtist: String?, cover: android.net.Uri?, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            if (!tagEditor.updateTags(ids, title, artist, album, albumArtist)) return@launch
            val coverFailed = cover != null && ids.size == 1 && !tagEditor.setArtwork(ids[0], cover)
            audioPlayer.refreshTags(ids.mapNotNull { dao.getById(it) })
            onDone(coverFailed)
        }
    }
}
