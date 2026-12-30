package com.abhinavxt.debforge.ui.video

import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.playback.AudioLists
import com.abhinavxt.debforge.data.playback.Playlist
import com.abhinavxt.debforge.data.playback.YouTubeMeta
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.data.youtube.YouTubeResolver
import com.abhinavxt.debforge.data.provider.ProviderRegistry
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.DownloadItem
import com.abhinavxt.debforge.domain.DefaultQuality
import com.abhinavxt.debforge.domain.FormatChoice
import com.abhinavxt.debforge.ui.youtube.isAudio
import com.abhinavxt.debforge.domain.YouTubeFormats
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.domain.YouTubeSearchResult
import com.abhinavxt.debforge.domain.YouTubeStream
import com.abhinavxt.debforge.domain.YouTubeSubtitle
import com.abhinavxt.debforge.domain.YouTubeVideo
import com.abhinavxt.debforge.domain.pickDefaultChoice
import com.abhinavxt.debforge.download.DownloadController
import com.abhinavxt.debforge.download.DownloadSpace
import com.abhinavxt.debforge.download.SpaceWarning
import com.abhinavxt.debforge.download.StorageAccess
import com.abhinavxt.debforge.download.youtube.EnqueueResult
import com.abhinavxt.debforge.download.youtube.YouTubeEnqueuer
import com.abhinavxt.debforge.player.AudioPlayer
import com.abhinavxt.debforge.player.UpNext
import com.abhinavxt.debforge.player.youtubeAudioTrack
import com.abhinavxt.debforge.domain.StreamKind
import com.abhinavxt.debforge.player.EnqueueOutcome
import com.abhinavxt.debforge.player.VideoLauncher
import com.abhinavxt.debforge.player.cast.DlnaCaster
import com.abhinavxt.debforge.player.youtube.YouTubeStreaming
import com.abhinavxt.debforge.ui.browse.PlayRequest
import com.abhinavxt.debforge.ui.browse.YtStream
import com.abhinavxt.debforge.ui.browse.youTubePlayRequest
import com.abhinavxt.debforge.ui.youtube.AddToPlaylistRequest
import com.abhinavxt.debforge.ui.youtube.playlistAddMessage
import com.abhinavxt.debforge.ui.youtube.toAddRequest
import com.abhinavxt.debforge.ui.youtube.youTubeDownloadItem
import com.abhinavxt.debforge.ui.youtube.youTubeSubtitleItem
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * What the watch page and the in-app player ask of the app beyond playing: other videos in place,
 * downloads, playlists and the audio queue, and the YouTube details of a stream started without them.
 * Results are told with toasts (the watch page has no snackbar of its own).
 */
@HiltViewModel
class VideoHostViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    val launcher: VideoLauncher,
    val settings: SettingsStore,
    val caster: DlnaCaster,
    private val resolver: YouTubeResolver,
    private val enqueuer: YouTubeEnqueuer,
    private val downloads: DownloadController,
    private val audioPlayer: AudioPlayer,
    private val audioLists: AudioLists,
    private val providers: ProviderRegistry,
    private val space: DownloadSpace,
    private val upNext: UpNext,
    private val handoff: com.abhinavxt.debforge.player.VideoHandoff,
) : ViewModel() {

    /** The queue handed over with the file [itemId] (both sides of it); empty when there is none. */
    fun queueOf(itemId: String): UpNext.Queue = upNext.take(itemId)

    private data class PendingAsk(
        val video: YouTubeVideo, val choices: List<FormatChoice>, val selected: FormatChoice, val from: Long,
        /** The user changed the quality, so a download of another one does not stand in for it. */
        val picked: Boolean = false,
    )

    private val _ask = MutableStateFlow<PendingAsk?>(null)

    /** The related video being resolved; a newer tap replaces it. */
    private var relatedJob: Job? = null

    // The collector below runs at once on Main.immediate: every property cancelRelated() touches must be declared ABOVE this block.
    init {
        // Closed while a related video was still being looked up: it must not open the video again.
        viewModelScope.launch { launcher.active.collect { if (it == null) cancelRelated() } }
    }

    /** The debrid service's name for the source line; null for what is not one. */
    fun providerName(id: ProviderId): String? =
        if (id == ProviderId.DIRECT || id == ProviderId.LOCAL) null else runCatching { providers[id].info.displayName }.getOrNull()

    private fun toast(res: Int, vararg args: Any) =
        Toast.makeText(context, context.getString(res, *args), Toast.LENGTH_LONG).show()

    private val detailsLoader = WatchDetailsLoader(viewModelScope) { id -> resolver.resolve(YouTubeLinks.watchUrl(id)) }

    /**
     * The related videos and channel of the streamed video [videoId] now playing (null: not a stream). [known] when
     * it is already looked up; a history row or a link has none yet. [token] is the video shown.
     */
    fun loadDetails(token: Long, videoId: String?, known: YouTubeVideo?, show: (YouTubeVideo?, Boolean) -> Unit) =
        detailsLoader.load(videoId, known, show) { video ->
            // Only the opened video's details are kept with it; a later queue item's are not its.
            if (launcher.active.value?.request?.youtube?.videoId == video.id) launcher.detailsArrived(token, video)
        }

    /**
     * A related video: its downloaded copy if there is one, else resolved, then played in place (the one playing is
     * saved first). A second tap replaces a
     * first still resolving, and a result that arrives after the video was closed or replaced is dropped.
     */
    fun playRelated(result: YouTubeSearchResult, loading: () -> Unit, failed: () -> Unit) {
        relatedJob?.cancel()
        val from = launcher.active.value?.token ?: return
        val moves = launcher.session.moves
        /** False once the video was closed or replaced, or the queue moved on: this older tap must not override that. */
        fun wanted(): Boolean {
            if (!relatedStillWanted(from, launcher.active.value?.token)) return false
            if (moves == launcher.session.moves) return true
            failed() // the loading state goes
            return false
        }
        loading()
        relatedJob = viewModelScope.launch {
            try {
                val quality = settings.youTubeQualityFlow.first()
                // Before the lookup, so a downloaded video plays offline and without the quality sheet.
                if (playDownloaded(::wanted, YouTubeLinks.videoId(result.url), quality == DefaultQuality.AUDIO)) return@launch
                val video = resolver.resolve(result.url)
                if (!wanted()) return@launch
                val choices = YouTubeFormats.choices(video.streams, Build.VERSION.SDK_INT, video.durationSec)
                if (quality == DefaultQuality.ASK) {
                    // "Ask every time": the page shows the quality sheet; the tap plays once a row is chosen.
                    val first = pickDefaultChoice(choices, DefaultQuality.BEST) ?: choices.firstOrNull()
                    if (first == null) { toast(R.string.yt_err_unavailable); return@launch failed() }
                    openAsk(video, choices, first, from)
                    return@launch failed()
                }
                val choice = YouTubeStreaming.quickPlayChoice(quality, choices)
                    ?: pickDefaultChoice(choices, quality)
                    ?: choices.firstOrNull { it.videoItag != null }
                if (!wanted()) return@launch
                if (choice == null || !playChoice(video, choice)) {
                    toast(R.string.yt_err_unavailable)
                    failed()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!wanted()) return@launch
                toast(R.string.yt_err_unavailable)
                failed()
            }
        }
    }

    /** The quality sheet of a related video when the setting is "ask every time"; null when none is open. */
    val ask: StateFlow<WatchFormats?> = _ask.map { a -> a?.let { WatchFormats(it.choices, it.selected) } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    internal fun openAsk(video: YouTubeVideo, choices: List<FormatChoice>, selected: FormatChoice, from: Long) {
        _ask.value = PendingAsk(video, choices, selected, from)
    }

    fun askSelect(choice: FormatChoice) = _ask.update { it?.copy(selected = choice, picked = true) }

    fun askMode(audio: Boolean) {
        val a = _ask.value ?: return
        if (a.selected.isAudio == audio) return
        val inMode = a.choices.filter { it.isAudio == audio }
        (inMode.firstOrNull { it.isDefault } ?: inMode.firstOrNull())?.let(::askSelect)
    }

    fun askDismiss() { _ask.value = null }

    /** Play in the quality sheet: opens the related video in place, if the video it was asked from is still shown. */
    fun askPlay() {
        val a = _ask.value ?: return
        _ask.value = null
        if (!relatedStillWanted(a.from, launcher.active.value?.token)) return
        relatedJob?.cancel()
        val moves = launcher.session.moves
        fun wanted() = relatedStillWanted(a.from, launcher.active.value?.token) && moves == launcher.session.moves
        relatedJob = viewModelScope.launch {
            // A picked quality takes only a copy that has it: any other is streamed.
            if (playDownloaded(::wanted, a.video.id, a.selected.isAudio, a.selected.takeIf { a.picked }, a.video.streams)) return@launch
            if (wanted() && !playChoice(a.video, a.selected)) toast(R.string.yt_err_unavailable)
        }
    }

    /**
     * Plays the downloaded copy of [videoId] in place of the video shown; false when there is none that will do (see
     * [com.abhinavxt.debforge.player.acceptsCopy]). True also when it is no longer [wanted]: nothing more to do then.
     */
    private suspend fun playDownloaded(
        wanted: () -> Boolean, videoId: String?, audio: Boolean, picked: FormatChoice? = null, streams: List<YouTubeStream> = emptyList(),
    ): Boolean {
        if (videoId == null) return false
        fun accept(ref: YouTubeLinks.Ref) = com.abhinavxt.debforge.player.acceptsCopy(ref, picked, streams)
        if (audio) {
            val track = handoff.localAudioTrack(videoId, ::accept) ?: return false
            if (wanted()) {
                launcher.close()
                audioPlayer.play(listOf(track), 0)
            }
        } else {
            val request = handoff.localVideoRequest(videoId, accept = ::accept) ?: return false
            if (wanted()) launcher.open(context, request)
        }
        return true
    }

    /**
     * Plays [choice] of a related video: a video choice in place of the one shown; an audio choice (Listen, or the
     * default quality "Audio") in the audio player, as the YouTube tab does, closing the video (its position is saved).
     * False when the choice has no stream to play.
     */
    private fun playChoice(video: YouTubeVideo, choice: FormatChoice): Boolean {
        if (choice.isAudio) {
            val stream = video.streams.firstOrNull { it.itag == choice.audioItag && it.kind == StreamKind.AUDIO } ?: return false
            launcher.close()
            audioPlayer.play(listOf(youtubeAudioTrack(video, stream)), 0)
            return true
        }
        // Keep the language that is on, when this video has it; else none.
        val subtitle = com.abhinavxt.debforge.player.youtube.pickSubtitle(video.subtitles, launcher.session.selectedSubtitle())
        val request = youTubePlayRequest(video, choice, listOfNotNull(subtitle)) ?: return false
        launcher.open(context, request, video = video)
        return true
    }

    /** The video was closed: a related video still resolving must not open it again. */
    fun cancelRelated() {
        _ask.value = null
        relatedJob?.cancel()
        relatedJob = null
    }

    // --- the audio queue and playlists ----------------------------------------------

    fun addToQueue(result: YouTubeSearchResult) {
        val id = YouTubeLinks.videoId(result.url) ?: return
        queue(id, YouTubeMeta(result.title, result.channel?.takeIf { it.isNotBlank() }, result.durationSec.toInt().takeIf { it > 0 }))
    }

    fun addToQueue(video: YouTubeVideo) =
        queue(video.id, YouTubeMeta(video.title, video.uploader.takeIf { it.isNotBlank() }, video.durationSec.toInt().takeIf { it > 0 }))

    private fun queue(id: String, meta: YouTubeMeta) {
        viewModelScope.launch {
            try {
                when (audioPlayer.enqueueYouTube(id, meta)) {
                    EnqueueOutcome.ALREADY_QUEUED -> toast(R.string.yt_queue_already)
                    else -> toast(R.string.yt_queue_added)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(R.string.yt_err_unavailable)
            }
        }
    }

    suspend fun playlists(): List<Playlist> = audioLists.snapshot().playlists

    fun addToPlaylist(req: AddToPlaylistRequest, listId: String, mode: com.abhinavxt.debforge.data.playback.YouTubeMode) {
        viewModelScope.launch {
            val name = audioLists.snapshot().playlists.firstOrNull { it.id == listId }?.name.orEmpty()
            val result = audioLists.addYouTube(listId, req.videoId, mode, req.meta)
            toast(playlistAddMessage(result, mode), name)
        }
    }

    fun addToNewPlaylist(req: AddToPlaylistRequest, name: String, mode: com.abhinavxt.debforge.data.playback.YouTubeMode) {
        viewModelScope.launch {
            val id = audioLists.create(name, com.abhinavxt.debforge.ui.youtube.playlistKindFor(mode))
            if (id.isEmpty()) toast(R.string.yt_pl_failed) else addToPlaylist(req, id, mode)
        }
    }

    // --- downloads -------------------------------------------------------------------

    /** The selected quality of the playing YouTube video (and its subtitle) to the downloads. */
    fun downloadYouTube(video: YouTubeVideo, choice: FormatChoice, subtitle: YouTubeSubtitle?) {
        viewModelScope.launch {
            if (!StorageAccess.canWrite(context, settings.downloadDirFlow.first())) return@launch toast(R.string.add_needs_storage)
            val item = enqueuer.itemFor(video, choice)
            val sub = subtitle?.takeIf { choice.videoItag != null }?.let { youTubeSubtitleItem(item, it) }
            val first = enqueuer.tryEnqueue(item, video.thumbnailUrl)
            val second = sub?.let { enqueuer.tryEnqueue(it, null) }
            toast(
                when {
                    first == EnqueueResult.QUEUED -> if (second == EnqueueResult.FAILED) R.string.yt_queued_no_subtitle else R.string.yt_queued
                    first == EnqueueResult.ALREADY_QUEUED -> if (second == EnqueueResult.QUEUED) R.string.yt_subtitle_added else R.string.yt_already_queued
                    else -> R.string.yt_err_queue
                }
            )
        }
    }

    private val _spaceWarning = MutableStateFlow<SpaceWarning?>(null)
    /** Not enough free space for the file "Download" asked for: the page asks before queueing (as the Library does). */
    val spaceWarning: StateFlow<SpaceWarning?> = _spaceWarning.asStateFlow()

    /** A debrid stream's file to the downloads; short of space, asks through [spaceWarning] first. */
    fun downloadFile(item: DownloadItem) {
        viewModelScope.launch {
            if (!StorageAccess.canWrite(context, settings.downloadDirFlow.first())) return@launch toast(R.string.add_needs_storage)
            val warning = runCatching { space.warningFor(listOf(item)) }.getOrNull()
            if (warning != null) _spaceWarning.value = warning else enqueueFile(item)
        }
    }

    /** "Queue anyway" in the space warning. */
    fun confirmSpaceWarning() {
        val w = _spaceWarning.value ?: return
        _spaceWarning.value = null
        viewModelScope.launch { w.items.forEach { enqueueFile(it) } }
    }

    fun dismissSpaceWarning() {
        _spaceWarning.value = null
    }

    private suspend fun enqueueFile(item: DownloadItem) {
        try {
            downloads.enqueue(item, foreground = true)
            toast(R.string.msg_added_one, item.filename)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            toast(R.string.yt_err_queue)
        }
    }

    /** "Download instead" for a YouTube stream that could not be kept going: queues it, says so, then [done]. */
    fun downloadFailedStream(yt: YtStream, title: String, uri: android.net.Uri, subtitles: List<com.abhinavxt.debforge.domain.SubtitleLink>, done: () -> Unit) {
        val ref = YouTubeLinks.parseSourceRef(yt.ref)
        viewModelScope.launch {
            if (ref == null || !StorageAccess.canWrite(context, settings.downloadDirFlow.first())) {
                toast(R.string.add_needs_storage)
                done()
                return@launch
            }
            val item = youTubeDownloadItem(
                videoId = yt.videoId, title = title, uploader = yt.uploader.ifBlank { null }, videoItag = ref.videoItag,
                audioItag = ref.audioItag, extension = yt.extension, height = yt.height, estimatedBytes = 0, url = uri.toString(),
            )
            val sub = subtitles.firstOrNull { !it.url.startsWith("file:") && it.language != null }?.let {
                youTubeSubtitleItem(item, YouTubeSubtitle(it.language!!, it.label, it.url, false))
            }
            val first = enqueuer.tryEnqueue(item, com.abhinavxt.debforge.ui.youtube.youTubeThumbnailUrl(yt.videoId))
            var message = when (first) {
                EnqueueResult.QUEUED -> R.string.yt_queued
                EnqueueResult.ALREADY_QUEUED -> R.string.yt_already_queued
                else -> R.string.yt_err_queue
            }
            if (first == EnqueueResult.QUEUED && sub != null && enqueuer.tryEnqueue(sub, null) == EnqueueResult.FAILED) message = R.string.yt_queued_no_subtitle
            toast(message)
            done()
        }
    }
}

/** Pure: a related video resolved for the video [from] still opens only while that same video is shown ([now]). */
internal fun relatedStillWanted(from: Long, now: Long?): Boolean = now == from
