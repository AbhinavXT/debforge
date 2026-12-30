package com.abhinavxt.debforge.download.youtube

import android.content.Context
import android.os.Build
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.YouTubeRefState
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.data.youtube.YouTubeResolver
import com.abhinavxt.debforge.di.ApiHttpClient
import com.abhinavxt.debforge.di.ApplicationScope
import com.abhinavxt.debforge.domain.DefaultQuality
import com.abhinavxt.debforge.domain.DownloadItem
import com.abhinavxt.debforge.domain.FormatChoice
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.YouTubeFormats
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.domain.YouTubeSearchResult
import com.abhinavxt.debforge.domain.YouTubeVideo
import com.abhinavxt.debforge.domain.pickDefaultChoice
import com.abhinavxt.debforge.download.DownloadController
import com.abhinavxt.debforge.ui.youtube.playlistPrefix
import com.abhinavxt.debforge.ui.youtube.saveYouTubeThumbnail
import com.abhinavxt.debforge.ui.youtube.youTubeDownloadItem
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

/** Where a playlist's files go: with the organise layout on, audio-only playlists sit under "Audio/". */
internal fun playlistSubfolder(folder: String, isAudio: Boolean, organize: Boolean): String? =
    folder.takeIf { it.isNotBlank() }?.let { if (organize && isAudio) "Audio/$it" else it }

/** One video's place in a download folder: its [folder], 1-based [index] (null = no number prefix and no track number, e.g. channel uploads), number [width] in digits, and [album] tag. */
data class PlaylistNaming(val folder: String, val index: Int?, val width: Int, val album: String)

/** videoId -> DONE or QUEUED from the stored `yt:` rows; FAILED does not count as downloaded. */
enum class PlaylistVideoStatus { DONE, QUEUED }

internal fun playlistStatusMap(rows: List<YouTubeRefState>): Map<String, PlaylistVideoStatus> {
    val out = HashMap<String, PlaylistVideoStatus>()
    for (r in rows) {
        val id = YouTubeLinks.parseSourceRef(r.originalLink)?.videoId ?: continue
        val s = when (r.state) {
            DownloadState.COMPLETED -> PlaylistVideoStatus.DONE
            DownloadState.QUEUED, DownloadState.DOWNLOADING, DownloadState.PAUSED -> PlaylistVideoStatus.QUEUED
            else -> continue
        }
        if (out[id] != PlaylistVideoStatus.DONE) out[id] = s
    }
    return out
}

/** What to download: the user's default quality, audio only, or the best video. */
enum class EnqueueMode { DEFAULT, AUDIO, VIDEO }

/** One ticked playlist row and where its file goes. */
data class BatchItem(val video: YouTubeSearchResult, val naming: PlaylistNaming?)

data class BatchResult(val added: Int, val already: Int, val failed: Int)

/** The row for a video queued from its list entry alone; the engine picks the format when it starts (see YouTubeSource). */
internal fun unsettledItem(video: YouTubeSearchResult, videoId: String, quality: DefaultQuality, naming: PlaylistNaming?, organize: Boolean): DownloadItem {
    val audio = quality == DefaultQuality.AUDIO
    val videoItag = YouTubeLinks.pickVideoItag(quality)
    return youTubeDownloadItem(
        videoId = videoId, title = video.title, uploader = video.channel?.ifBlank { null }, videoItag = videoItag, audioItag = 0,
        extension = if (audio) "m4a" else "mp4", height = -(videoItag ?: 0), estimatedBytes = 0, url = null,
        subfolder = naming?.let { playlistSubfolder(it.folder, audio, organize) },
        album = naming?.album, trackNo = naming?.index,
        namePrefix = naming?.index?.let { playlistPrefix(it, naming.width) }.orEmpty(),
    )
}

/** What happened to a queued item. */
enum class EnqueueResult {
    QUEUED, ALREADY_QUEUED,

    /** Could not be queued right now (e.g. storage); worth retrying later. */
    FAILED,

    /** The video resolved but has no format to download (e.g. a live stream); retrying cannot help. */
    NO_FORMAT,
}

/** The choice to download for [mode]; [quality] is the default-quality setting. Null when there are no choices. */
internal fun choiceForMode(choices: List<FormatChoice>, mode: EnqueueMode, quality: DefaultQuality): FormatChoice? = when (mode) {
    EnqueueMode.DEFAULT -> pickDefaultChoice(choices, quality)
    EnqueueMode.AUDIO -> pickDefaultChoice(choices, DefaultQuality.AUDIO)
    EnqueueMode.VIDEO -> pickDefaultChoice(
        choices, if (quality == DefaultQuality.ASK || quality == DefaultQuality.AUDIO) DefaultQuality.BEST else quality,
    )
}

/**
 * Resolves a YouTube video, picks its format, builds the download row and queues it through
 * [DownloadController] (which applies the Wi-Fi, charging and window rules). Needs no UI, so the
 * background checker can use it too.
 */
@Singleton
class YouTubeEnqueuer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val resolver: YouTubeResolver,
    private val downloads: DownloadController,
    private val dao: DownloadDao,
    private val settings: SettingsStore,
    @ApiHttpClient private val http: OkHttpClient,
    @ApplicationScope private val scope: CoroutineScope,
) {
    /** Held while a batch inserts, so a second one queues after it instead of between its rows. */
    private val batches = Mutex()

    /**
     * Queues [items] in order without looking any video up, so it is quick and needs no screen: cancelling the caller's
     * await does not stop it, cancelling the result does (rows already added stay). Thumbnails follow afterwards.
     */
    fun enqueueAll(
        items: List<BatchItem>, quality: DefaultQuality, audio: Boolean, onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Deferred<BatchResult> = scope.async(start = CoroutineStart.UNDISPATCHED) { // undispatched: batches line up in call order
        batches.withLock { insertAll(items, quality, audio, onProgress) }
    }

    private suspend fun insertAll(
        items: List<BatchItem>, quality: DefaultQuality, audio: Boolean, onProgress: (Int, Int) -> Unit,
    ): BatchResult {
        val wanted = if (audio) DefaultQuality.AUDIO else quality
        val organize = settings.organizeLibraryFlow.first()
        var added = 0; var already = 0; var failed = 0
        val thumbnails = mutableListOf<Pair<String?, String>>()
        try {
            items.forEachIndexed { i, (video, naming) ->
                currentCoroutineContext().ensureActive()
                onProgress(i + 1, items.size)
                val videoId = YouTubeLinks.videoId(video.url)
                val item = videoId?.let { unsettledItem(video, it, wanted, naming, organize && naming != null) }
                // Listed before the insert: a cancel can land after the row is written.
                item?.let { thumbnails += video.thumbnailUrl to it.id }
                val result = item?.let { insert(it, foreground = true) }
                when (result) {
                    EnqueueResult.QUEUED -> added++
                    EnqueueResult.ALREADY_QUEUED -> already++
                    else -> failed++
                }
                if (item != null && result != EnqueueResult.QUEUED) thumbnails.removeAt(thumbnails.lastIndex)
            }
        } finally {
            // Also after a cancel: the rows already added stay. A row that is not there gets no artwork file.
            scope.launch {
                thumbnails.forEach { (url, id) -> if (dao.getById(id) != null) saveYouTubeThumbnail(context, http, url, id) }
            }
        }
        return BatchResult(added, already, failed)
    }

    /**
     * Resolves [videoUrlOrId] and queues it per [mode]. [quality] overrides the default-quality setting.
     * Resolve failures throw (callers map them to messages); queueing failures return [EnqueueResult.FAILED], and a video with nothing to download [EnqueueResult.NO_FORMAT].
     */
    suspend fun enqueue(videoUrlOrId: String, mode: EnqueueMode = EnqueueMode.DEFAULT, quality: DefaultQuality? = null,
        foreground: Boolean = true,
        naming: PlaylistNaming? = null,
    ): EnqueueResult {
        val video = resolver.resolve(videoUrlOrId)
        val choices = YouTubeFormats.choices(video.streams, Build.VERSION.SDK_INT, video.durationSec)
        val pick = choiceForMode(choices, mode, quality ?: settings.youTubeQualityFlow.first()) ?: return EnqueueResult.NO_FORMAT
        val organize = naming != null && settings.organizeLibraryFlow.first()
        return tryEnqueue(itemFor(video, pick, naming, organize), video.thumbnailUrl, foreground)
    }

    fun itemFor(video: YouTubeVideo, c: FormatChoice, naming: PlaylistNaming? = null, organize: Boolean = false): DownloadItem = youTubeDownloadItem(
        videoId = video.id, title = video.title, uploader = video.uploader, videoItag = c.videoItag, audioItag = c.audioItag,
        extension = c.extension, height = c.height, estimatedBytes = c.estimatedBytes,
        url = video.streams.firstOrNull { it.itag == (c.videoItag ?: c.audioItag) }?.url,
        subfolder = naming?.let { playlistSubfolder(it.folder, c.videoItag == null, organize) },
        album = naming?.album, trackNo = naming?.index,
        namePrefix = naming?.index?.let { playlistPrefix(it, naming.width) }.orEmpty(),
    )

    /** Ids of the videos already downloaded or queued, in any quality (failed ones do not count). */
    suspend fun downloadedVideoIds(): Set<String> = playlistStatusMap(dao.observeYouTubeRefs().first()).keys

    /** Re-queues the download [id] when it exists and FAILED (the downloads screen's retry). True when it did. */
    suspend fun retryIfFailed(id: String): Boolean = try {
        if (dao.getById(id)?.state != com.abhinavxt.debforge.domain.DownloadState.FAILED) false
        else downloads.retry(id)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    /** Queues [item] and says what happened: QUEUED, ALREADY_QUEUED or FAILED. */
    suspend fun tryEnqueue(item: DownloadItem, thumbnailUrl: String?, foreground: Boolean = true): EnqueueResult {
        val result = insert(item, foreground)
        if (result == EnqueueResult.QUEUED) saveYouTubeThumbnail(context, http, thumbnailUrl, item.id)
        return result
    }

    private suspend fun insert(item: DownloadItem, foreground: Boolean): EnqueueResult {
        try {
            // enqueue ignores an id it already has, so ask first and report what really happens.
            // A row that picked its format after queueing holds that ref under another id.
            if (dao.getById(item.id) != null ||
                YouTubeLinks.isSourceRef(item.sourceRef) && dao.isSourceRefUsed(item.sourceRef, item.id)
            ) return EnqueueResult.ALREADY_QUEUED
            downloads.enqueue(item, foreground = foreground)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return EnqueueResult.FAILED
        }
        return EnqueueResult.QUEUED
    }
}
