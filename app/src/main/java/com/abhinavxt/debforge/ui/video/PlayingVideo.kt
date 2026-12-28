package com.abhinavxt.debforge.ui.video

import com.abhinavxt.debforge.domain.DownloadItem
import com.abhinavxt.debforge.domain.YouTubeVideo
import com.abhinavxt.debforge.player.QueuedEpisode
import com.abhinavxt.debforge.player.session.SwitchedVideo
import com.abhinavxt.debforge.player.session.upcomingKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/*
 * The watch page follows the video the engine is playing, not only the one that was opened: the queue
 * (episodes, a playlist) moves on inside the same player.
 */

/**
 * What is already known of the streamed video [streamingId] (null: not a stream): the one the queue [switched] to,
 * or the one opened ([opened]). Null when neither is it, so it has to be looked up.
 */
internal fun knownVideo(streamingId: String?, opened: YouTubeVideo?, switched: SwitchedVideo?): YouTubeVideo? =
    listOfNotNull(switched?.video, opened).firstOrNull { it.id == streamingId }

/** Loads the details of one video at a time: a newer [load] drops the lookup before it. */
internal class WatchDetailsLoader(
    private val scope: CoroutineScope,
    private val resolve: suspend (videoId: String) -> YouTubeVideo?,
) {
    private var job: Job? = null

    /**
     * Shows the details of [videoId] (null: not a YouTube stream): [known] at once, else looked up with [show]
     * told it is loading meanwhile; [found] gets a looked-up video.
     */
    fun load(videoId: String?, known: YouTubeVideo?, show: (YouTubeVideo?, Boolean) -> Unit, found: (YouTubeVideo) -> Unit = {}) {
        job?.cancel()
        if (videoId == null) return show(null, false)
        if (known != null) return show(known, false)
        show(null, true)
        job = scope.launch {
            val video = try {
                resolve(videoId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            ensureActive()
            video?.let(found)
            show(video, false)
        }
    }
}

/** The list rows for what comes after the playing item. */
internal fun upcomingRows(upcoming: List<QueuedEpisode>): List<EpisodeRow> =
    upcoming.zip(upcomingKeys(upcoming)) { it, key -> EpisodeRow(key, it.title, it.artworkUrl) }

/**
 * The library files of this video's queue, so the page can act on (download) the one now playing.
 * A playlist's stand-ins are not files and are left out.
 */
internal class QueueItems {
    private val seen = HashMap<String, DownloadItem>()

    fun note(opened: DownloadItem?, queued: List<QueuedEpisode>) {
        opened?.let { seen[it.id] = it }
        queued.forEach { if (it.lazy == null) seen[it.item.id] = it.item }
    }

    /** The file [itemId]; null when not known (then nothing is offered rather than the wrong file). */
    operator fun get(itemId: String?): DownloadItem? = itemId?.let { seen[it] }
}
