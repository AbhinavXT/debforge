package com.abhinavxt.debforge.player

import com.abhinavxt.debforge.domain.DownloadItem
import com.abhinavxt.debforge.domain.Subtitles
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where a queued item of a video playlist comes from; resolved only just before it plays ([VideoPlaylist.resolve]).
 */
sealed interface LazySource {
    /** A finished download, by its download id. */
    data class Local(val downloadId: String) : LazySource
    /** A YouTube video: a local video download of it if there is one, else streamed. */
    data class YouTube(val videoId: String, val thumbnail: String? = null) : LazySource
}

/** One episode waiting its turn: links are fetched only when it's about to play. */
data class QueuedEpisode(
    /** For a [lazy] item a stand-in whose id is the item's key (download id, or `ytstream:<id>`); no link yet. */
    val item: DownloadItem,
    val title: String,
    val showKey: String?,
    /** Its subtitle files (from the same torrent), not yet resolved. */
    val subtitles: List<Subtitles.Found>,
    /** Set for a video playlist's item: what to resolve just before it plays. Null = an episode ([item]'s own link). */
    val lazy: LazySource? = null,
    /** A picture for lists (the YouTube thumbnail); null when none. */
    val artworkUrl: String? = null
)

/**
 * Hands the episodes around the one playing from the Library to the player,
 * in memory: a few episodes with their subtitle files don't belong in an
 * Intent. Keyed by the file that started playing, so a stale list is never
 * used for another video. Lost if Android kills the process mid-episode;
 * the player then simply has no next or previous episode.
 */
@Singleton
class UpNext @Inject constructor() {

    /**
     * [current] is the file starting; [next] and [previous] nearest first. [playlist]: a video playlist
     * ([VideoPlaylist]), which skips unavailable items and goes on to the next one at the end; with
     * [followsAutoplay] (one video tapped, not "Play all") it goes on only if "Autoplay next episode" is on.
     */
    data class Queue(
        val current: QueuedEpisode? = null,
        val next: List<QueuedEpisode> = emptyList(),
        val previous: List<QueuedEpisode> = emptyList(),
        val playlist: Boolean = false,
        val followsAutoplay: Boolean = false
    )

    @Volatile private var forItemId: String? = null
    @Volatile private var queue = Queue()

    fun set(forItemId: String, queue: Queue) {
        this.forItemId = forItemId
        this.queue = queue
    }

    /** The queue for [itemId], or empty if it was set for something else. */
    fun take(itemId: String): Queue = if (itemId == forItemId) queue else Queue()
}
