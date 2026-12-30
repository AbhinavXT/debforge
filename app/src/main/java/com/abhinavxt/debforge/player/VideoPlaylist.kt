package com.abhinavxt.debforge.player

import com.abhinavxt.debforge.domain.DownloadItem
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.domain.YouTubeVideo
import com.abhinavxt.debforge.player.youtube.YouTubeStreaming
import com.abhinavxt.debforge.ui.browse.PlayRequest
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

/** One item of a video playlist to play: a finished download, or a YouTube video. */
sealed interface QueueSource {
    data class Local(val downloadId: String, val title: String) : QueueSource
    data class YouTube(val videoId: String, val title: String, val channel: String?, val durationSec: Int?) : QueueSource
}

/** A queue item resolved to something playable: the request, and for a streamed YouTube video the video it came from. */
data class ResolvedItem(val request: PlayRequest, val video: YouTubeVideo?)

/**
 * A playlist that started: open [request] as usual (a streamed YouTube video has [video]; a download or a YouTube
 * video found downloaded has none). [skipped]: unavailable items passed over before it.
 */
data class Started(val request: PlayRequest, val video: YouTubeVideo?, val skipped: Int)

/**
 * Plays a list of videos (a YouTube playlist, a saved video playlist mixing downloads and YouTube videos) as one
 * queue in the video player: Next / Previous, the "Next:" card, and going on by itself at the end. Each item is
 * looked up only just before it plays (a download if the YouTube video was downloaded, else its stream). The only
 * entry point for screens; the queue is in memory like [UpNext] (lost if Android kills the app).
 */
@Singleton
class VideoPlaylist @Inject constructor(
    private val handoff: VideoHandoff,
    private val localPlayback: LocalPlayback,
    private val upNext: UpNext
) {
    /**
     * Resolves the item at [startIndex] (passing over up to [MAX_SKIPS] unavailable ones) and hands the rest to
     * the player as a playlist queue; null when nothing playable was found. With [shuffle] the start item plays
     * first and the rest in random order (a negative [startIndex] picks a random first item too); without it
     * the items before the start one are Previous. [followsAutoplay]: see [UpNext.Queue].
     */
    suspend fun start(items: List<QueueSource>, startIndex: Int, shuffle: Boolean, followsAutoplay: Boolean = false): Started? {
        val built = buildPlaylist(items, startIndex, shuffle, Random.Default) { resolve(it) } ?: return null
        upNext.set(built.key, built.queue.copy(followsAutoplay = followsAutoplay))
        return built.started
    }

    /**
     * [source] as something to play now, a download preferred over a stream; null when it can't be played. Free of
     * side effects (no [UpNext] queue set, the subtitle carried over from audio left in place), so it is safe for
     * lookups ahead of time and for switches that may be called off.
     */
    suspend fun resolve(source: LazySource): ResolvedItem? = resolveLazy(
        source,
        local = { localPlayback.requestFor(it, setUpNext = false) },
        localVideo = { handoff.localVideoRequest(it, setUpNext = false) },
        stream = { handoff.youTubeVideo(it, useCarried = false) }
    )

    companion object {
        /** Unavailable items passed over in a row before giving up. */
        const val MAX_SKIPS = 3
    }
}

/** What [VideoPlaylist.start] hands over: the request to open, and the queue to set for its [key]. */
internal data class BuiltPlaylist(val started: Started, val key: String, val queue: UpNext.Queue)

/** The order to play [size] items in: [ahead] starts with the first to play, [behind] is Previous (nearest first). */
internal data class QueueOrder(val ahead: List<Int>, val behind: List<Int>)

internal fun queueOrder(size: Int, startIndex: Int, shuffle: Boolean, random: Random): QueueOrder {
    if (size <= 0) return QueueOrder(emptyList(), emptyList())
    val start = when {
        startIndex in 0 until size -> startIndex
        shuffle -> random.nextInt(size)
        else -> 0
    }
    if (shuffle) return QueueOrder(listOf(start) + (0 until size).filter { it != start }.shuffled(random), emptyList())
    return QueueOrder((start until size).toList(), (start - 1 downTo 0).toList())
}

/** A resolved item at [index] of the list tried, after [skipped] that could not be played. */
internal data class Playable<R>(val index: Int, val value: R, val skipped: Int)

/**
 * The first of [items] that [resolve] can play, trying the next one after a failure (null or an error) up to
 * [maxSkips] times; null when none could be. Cancellation is not a failure: it goes on up.
 */
internal suspend fun <T, R : Any> firstPlayable(items: List<T>, maxSkips: Int, resolve: suspend (T) -> R?): Playable<R>? {
    var failures = 0
    for ((index, item) in items.withIndex()) {
        val value = try {
            resolve(item)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (value != null) return Playable(index, value, failures)
        if (++failures > maxSkips) return null
    }
    return null
}

/** The key the player looks the queue up by ([UpNext.take]): the file's id, or the YouTube stream's position key. */
internal fun queueKey(request: PlayRequest): String =
    request.item?.id ?: request.youtube?.let { YouTubeStreaming.streamPositionKey(it.videoId, audioOnly = false) } ?: request.uri.toString()

/** [source] as a queue entry: resolved later; its id is what the item is known by before then. */
internal fun queuedFor(source: QueueSource): QueuedEpisode = when (source) {
    is QueueSource.Local -> QueuedEpisode(
        item = standIn(source.downloadId, ""),
        title = source.title,
        showKey = null,
        subtitles = emptyList(),
        lazy = LazySource.Local(source.downloadId)
    )
    is QueueSource.YouTube -> {
        val thumbnail = com.abhinavxt.debforge.data.playback.PlaylistEntry.thumbnailUrl(source.videoId)
        QueuedEpisode(
            item = standIn(YouTubeStreaming.streamPositionKey(source.videoId, audioOnly = false), YouTubeLinks.watchUrl(source.videoId)),
            title = source.title,
            showKey = null,
            subtitles = emptyList(),
            lazy = LazySource.YouTube(source.videoId, thumbnail),
            artworkUrl = thumbnail
        )
    }
}

private fun standIn(id: String, sourceRef: String) = DownloadItem(
    id = id,
    provider = ProviderId.DIRECT,
    filename = "",
    sourceRef = sourceRef,
    downloadUrl = null,
    host = "",
    filesize = 0,
    maxConnections = 1,
    addedAt = null
)

/** Orders [items], resolves the first playable one from [startIndex] on and builds the playlist queue around it. */
internal suspend fun buildPlaylist(
    items: List<QueueSource>,
    startIndex: Int,
    shuffle: Boolean,
    random: Random,
    resolve: suspend (LazySource) -> ResolvedItem?
): BuiltPlaylist? {
    val order = queueOrder(items.size, startIndex, shuffle, random)
    val ahead = order.ahead.map { queuedFor(items[it]) }
    val pick = firstPlayable(ahead, VideoPlaylist.MAX_SKIPS) { resolve(it.lazy!!) } ?: return null
    val request = pick.value.request
    val queue = UpNext.Queue(
        current = ahead[pick.index],
        next = ahead.drop(pick.index + 1),
        previous = order.behind.map { queuedFor(items[it]) },
        playlist = true
    )
    return BuiltPlaylist(Started(request, pick.value.video, pick.skipped), queueKey(request), queue)
}

/** [source] resolved: a download by id; a YouTube video as its local video download if any, else streamed. */
internal suspend fun resolveLazy(
    source: LazySource,
    local: suspend (String) -> PlayRequest?,
    localVideo: suspend (String) -> PlayRequest?,
    stream: suspend (String) -> YouTubeOpen?
): ResolvedItem? = when (source) {
    is LazySource.Local -> local(source.downloadId)?.let { ResolvedItem(it, null) }
    is LazySource.YouTube -> localVideo(source.videoId)?.let { ResolvedItem(it, null) }
        ?: stream(source.videoId)?.let { ResolvedItem(it.request, it.video) }
}
