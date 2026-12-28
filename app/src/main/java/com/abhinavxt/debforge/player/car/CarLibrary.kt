package com.abhinavxt.debforge.player.car

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.history.HistoryKind
import com.abhinavxt.debforge.data.history.PlayHistory
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.data.playback.AudioLists
import com.abhinavxt.debforge.data.playback.ListKind
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.data.profile.ProfileAccess
import com.abhinavxt.debforge.data.subscriptions.SubscriptionKind
import com.abhinavxt.debforge.data.subscriptions.SubscriptionRepository
import com.abhinavxt.debforge.data.youtube.decodeEntities
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.FileKind
import com.abhinavxt.debforge.domain.kindOf
import com.abhinavxt.debforge.download.LocalFiles
import com.abhinavxt.debforge.download.artworkContentUri
import com.abhinavxt.debforge.download.artworkFile
import com.abhinavxt.debforge.player.AudioPlayer
import com.abhinavxt.debforge.player.BackgroundPlayback
import com.abhinavxt.debforge.player.WidgetAction
import com.abhinavxt.debforge.player.audioTrackFor
import com.abhinavxt.debforge.player.audioTracksFor
import com.abhinavxt.debforge.player.podcastTrack
import com.abhinavxt.debforge.ui.history.continueListening
import com.abhinavxt.debforge.ui.history.decodeHidden
import com.abhinavxt.debforge.ui.media.AudioGroup
import com.abhinavxt.debforge.ui.media.BrowseMode
import com.abhinavxt.debforge.ui.media.GroupMarker
import com.abhinavxt.debforge.ui.media.PlaylistRow
import com.abhinavxt.debforge.ui.media.SMART_LISTS
import com.abhinavxt.debforge.ui.media.SMART_MOST
import com.abhinavxt.debforge.ui.media.SMART_NEVER
import com.abhinavxt.debforge.ui.media.SMART_RECENT
import com.abhinavxt.debforge.ui.media.YouTubeLocals
import com.abhinavxt.debforge.ui.media.displayTitle
import com.abhinavxt.debforge.ui.media.groupsOf
import com.abhinavxt.debforge.ui.media.mixedQueueFor
import com.abhinavxt.debforge.ui.media.playlistRows
import com.abhinavxt.debforge.ui.media.smartList
import com.abhinavxt.debforge.ui.media.tracksOf
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** [items] of one [page]; everything when [pageSize] is huge (a car that does not page). */
internal fun <T> pageOf(items: List<T>, page: Int, pageSize: Int): List<T> {
    if (page < 0 || pageSize <= 0) return emptyList()
    val from = page.toLong() * pageSize
    return if (from >= items.size) emptyList() else items.subList(from.toInt(), minOf(items.size.toLong(), from + pageSize).toInt())
}

/** A playable row names the list it was shown in, so playing it queues that list. */
internal fun playId(parent: String, entry: String): String = "play/${Uri.encode(parent)}/${Uri.encode(entry)}"

/** The (list, entry) of a [playId], or null when [id] is not one. */
internal fun parsePlayId(id: String): Pair<String, String>? =
    id.split('/').takeIf { it.size == 3 && it[0] == "play" }?.let { Uri.decode(it[1]) to Uri.decode(it[2]) }

/** The lists built from the profile's own history: not shown until it is passed. */
internal fun carHides(node: String, passed: Boolean): Boolean =
    !passed && (node == "continue" || node == SMART_MOST || node == SMART_NEVER)

/** The browse tree a car shows, and playing its rows. Car screens show four root tabs at most, so favourites head the playlists. */
@Singleton
class CarLibrary @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloads: DownloadDao,
    private val lists: AudioLists,
    private val subs: SubscriptionRepository,
    private val history: PlayHistory,
    private val settings: SettingsStore,
    private val audio: AudioPlayer,
    private val access: ProfileAccess
) {
    val root: MediaItem = folder(ROOT, context.getString(R.string.app_name))

    /** Null for an unknown node. */
    suspend fun children(parent: String): List<MediaItem>? = withContext(Dispatchers.Default) {
        val passed = access.passed()
        if (carHides(parent, passed)) return@withContext emptyList()
        when {
            parent == ROOT -> listOfNotNull(
                folder(CONTINUE, context.getString(R.string.home_continue_listening)).takeUnless { carHides(CONTINUE, passed) },
                folder(MUSIC, context.getString(R.string.yt_mode_audio)),
                folder(PLAYLISTS, context.getString(R.string.yt_type_playlists)),
                folder(PODCASTS, context.getString(R.string.podcasts_chip))
            )
            parent == CONTINUE -> continueRows().map { playable(playId(CONTINUE, it.itemId), decodeEntities(it.title), null) }
            parent == MUSIC -> listOf(
                folder(TRACKS, context.getString(R.string.yt_type_all)),
                folder("$GROUPS${BrowseMode.ARTISTS}", context.getString(R.string.media_browse_artists)),
                folder("$GROUPS${BrowseMode.ALBUMS}", context.getString(R.string.media_browse_albums)),
                folder("$GROUPS${BrowseMode.FOLDERS}", context.getString(R.string.media_browse_folders))
            )
            parent == PLAYLISTS -> listOf(folder(FAVOURITES, context.getString(R.string.media_list_favourites))) +
                lists.snapshot().playlists.filter { it.kind == ListKind.AUDIO }.map { folder(PLAYLIST + it.id, it.name) } + smartFolders(passed)
            parent.startsWith(GROUPS) -> {
                val mode = modeOf(parent.removePrefix(GROUPS)) ?: return@withContext null
                groupsOf(audioRows(), mode, downloadRoot()).map { folder("$GROUP$mode:${it.key}", groupTitle(it, mode)) }
            }
            parent.startsWith(PLAYLIST) -> playlist(parent)?.map { r ->
                when (r) {
                    is PlaylistRow.Download -> trackItem(parent, r.entity, r.key)
                    is PlaylistRow.YouTube -> playable(playId(parent, r.key), r.title, r.channel)
                }
            }
            parent == PODCASTS -> subs.subscriptions.first().filter { it.kind == SubscriptionKind.PODCAST }.map { folder("$PODCAST${it.id}", it.title) }
            parent.startsWith(PODCAST) -> podcast(parent)?.let { sub ->
                subs.itemsOf(sub.id).first().filter { it.mediaUrl != null }.map { playable(playId(parent, it.itemKey), it.title, sub.title) }
            }
            else -> trackRows(parent)?.map { trackItem(parent, it, it.id) }
        }
    }

    /** The active profile changed: tells a connected car to read again the lists that differ per profile. */
    suspend fun onProfileChanged() = withContext(Dispatchers.Main.immediate) {
        val service = BackgroundPlayback.service ?: return@withContext
        // The smart playlists under PLAYLISTS come from the play counts.
        listOf(ROOT, CONTINUE, PLAYLISTS).forEach { service.childrenChanged(it, children(it)?.size ?: 0) }
    }

    /** [id] as a row; null when it is unknown. */
    suspend fun item(id: String): MediaItem? {
        if (id == ROOT) return root
        parsePlayId(id)?.let { (parent, _) -> return children(parent)?.firstOrNull { it.mediaId == id } }
        // A folder's own title is only shown by its parent.
        return children(id)?.let { folder(id, id) }
    }

    /** Plays a row's [id] through [AudioPlayer]; a blank one ("play music") resumes the saved queue. False when it is unknown or gone. */
    suspend fun play(id: String): Boolean {
        if (id.isBlank()) return audio.state.value.isPlaying || audio.playFromMediaKey(WidgetAction.TOGGLE)
        val (parent, entry) = parsePlayId(id) ?: return false
        if (carHides(parent, access.passed())) return false
        when {
            parent == CONTINUE -> {
                val e = continueRows().firstOrNull { it.itemId == entry } ?: return false
                val track = withContext(Dispatchers.IO) {
                    downloads.getById(e.sourceRef)
                        ?.takeIf { r -> r.state == DownloadState.COMPLETED && r.finalFilePath?.let(LocalFiles::exists) == true }
                        ?.let { audioTrackFor(context, it) }
                } ?: return false
                audio.playResuming(track, e.positionMs, e.durationMs)
            }
            parent.startsWith(PLAYLIST) -> {
                val rows = playlist(parent) ?: return false
                val at = rows.indexOfFirst { it.key == entry }.takeIf { it >= 0 } ?: return false
                val tracks = withContext(Dispatchers.IO) {
                    audioTracksFor(context, rows.filterIsInstance<PlaylistRow.Download>().map { it.entity })
                }.associateBy { it.id }
                val (entries, start) = mixedQueueFor(rows, at) { tracks[it.id] }
                if (entries.isEmpty()) return false
                audio.playMixed(entries, start)
            }
            parent.startsWith(PODCAST) -> {
                val sub = podcast(parent) ?: return false
                val item = subs.itemsOf(sub.id).first().firstOrNull { it.itemKey == entry } ?: return false
                val track = podcastTrack(context, downloads, sub, item) ?: return false
                subs.markSeen(sub.id, item.itemKey)
                audio.play(listOf(track), 0)
            }
            else -> {
                val rows = trackRows(parent) ?: return false
                val at = rows.indexOfFirst { it.id == entry }.takeIf { it >= 0 } ?: return false
                audio.playDownloads(rows, at)
            }
        }
        return true
    }

    private suspend fun audioRows(): List<DownloadEntity> =
        downloads.completed().filter { kindOf(it.filename) == FileKind.Audio }.sortedByDescending { it.updatedAt }

    /** The downloads of a list of downloads; null for an unknown list. */
    private suspend fun trackRows(parent: String): List<DownloadEntity>? = when {
        parent == TRACKS -> audioRows()
        parent == FAVOURITES -> lists.snapshot().favourites.let { favs -> audioRows().filter { it.id in favs } }
        parent in SMART_LISTS -> smartList(audioRows(), parent, audioPlays())
        parent.startsWith(GROUP) -> parent.removePrefix(GROUP).let { g ->
            modeOf(g.substringBefore(':'))?.let { tracksOf(audioRows(), it, g.substringAfter(':'), downloadRoot()) }
        }
        else -> null
    }

    /** Play count per audio history id, as the Media screen counts it. */
    private suspend fun audioPlays() = history.all().filter { it.kind == HistoryKind.AUDIO }.associate { it.itemId to it.playCount }

    /** Most played, Recently added and Never played, those that have tracks. */
    private suspend fun smartFolders(passed: Boolean): List<MediaItem> {
        val rows = audioRows()
        val plays = audioPlays()
        return SMART_LISTS.filter { !carHides(it, passed) && smartList(rows, it, plays).orEmpty().isNotEmpty() }.map { id ->
            folder(id, context.getString(when (id) {
                SMART_MOST -> R.string.media_list_most_played
                SMART_RECENT -> R.string.media_list_recently_added
                else -> R.string.media_list_never_played
            }))
        }
    }

    private suspend fun playlist(parent: String): List<PlaylistRow>? {
        val state = lists.snapshot()
        val list = state.typedPlaylists().firstOrNull { it.id == parent.removePrefix(PLAYLIST) && it.kind == ListKind.AUDIO } ?: return null
        val completed = downloads.completed()
        val audioById = completed.filter { kindOf(it.filename) == FileKind.Audio }.associateBy { it.id }
        return playlistRows(list.entries, audioById, state.ytMeta, YouTubeLocals.of(completed))
    }

    private suspend fun podcast(parent: String) = parent.removePrefix(PODCAST).toLongOrNull()?.let { subs.subscription(it) }
        ?.takeIf { it.kind == SubscriptionKind.PODCAST }

    private suspend fun continueRows() = continueListening(history.all(), decodeHidden(settings.continueHiddenFlow.first()))

    private suspend fun downloadRoot() = settings.downloadDirFlow.first()

    private fun modeOf(name: String) = BrowseMode.entries.firstOrNull { it.name == name }

    private fun groupTitle(g: AudioGroup, mode: BrowseMode): String = when (g.marker) {
        GroupMarker.ROOT -> context.getString(R.string.media_root_folder)
        GroupMarker.UNKNOWN -> context.getString(if (mode == BrowseMode.ALBUMS) R.string.media_unknown_album else R.string.audio_unknown_artist)
        null -> g.secondary?.let { "${g.name} - $it" } ?: g.name
    }

    private fun trackItem(parent: String, e: DownloadEntity, entry: String) =
        playable(playId(parent, entry), e.displayTitle(), e.artist, artworkFile(context, e.id).takeIf { it.exists() }?.let { artworkContentUri(context, it) })

    // Only local covers: group and podcast rows have none of ours.
    private fun folder(id: String, title: String) = row(id, title, null, null, browsable = true)
    private fun playable(id: String, title: String, artist: String?, art: Uri? = null) = row(id, title, artist, art, browsable = false)

    private fun row(id: String, title: String, artist: String?, art: Uri?, browsable: Boolean): MediaItem = MediaItem.Builder().setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(title).setArtist(artist).setArtworkUri(art).setIsBrowsable(browsable).setIsPlayable(!browsable)
                .setMediaType(if (browsable) MediaMetadata.MEDIA_TYPE_FOLDER_MIXED else MediaMetadata.MEDIA_TYPE_MUSIC).build()
        ).build()

    private companion object {
        const val ROOT = "root"
        const val CONTINUE = "continue"
        const val MUSIC = "music"
        const val TRACKS = "tracks"
        const val FAVOURITES = "favourites"
        const val PLAYLISTS = "playlists"
        const val PODCASTS = "podcasts"
        const val PLAYLIST = "playlist:"
        const val PODCAST = "podcast:"
        const val GROUPS = "groups:"
        const val GROUP = "group:"
    }
}
