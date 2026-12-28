package com.abhinavxt.debforge.player.session

import android.net.Uri
import android.widget.Toast
import androidx.media3.common.C
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.domain.DataResult
import com.abhinavxt.debforge.domain.Resume
import com.abhinavxt.debforge.domain.YouTubeVideo
import com.abhinavxt.debforge.player.QueuedEpisode
import com.abhinavxt.debforge.player.UpNext
import com.abhinavxt.debforge.player.VideoPlaylist
import com.abhinavxt.debforge.player.firstPlayable
import com.abhinavxt.debforge.player.queueKey
import com.abhinavxt.debforge.ui.browse.PlayRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/**
 * The episodes around the one playing in [VideoSession]: Next / Previous in the same player, the
 * "Next: …" card with its countdown, and fetching the next episode's links ahead of time. A video
 * playlist ([UpNext.Queue.playlist]) uses the same queue: its items are looked up just before they play,
 * it always goes on at the end, and unavailable items are skipped.
 */
internal class VideoEpisodes(private val s: VideoSession) {

    /** Settings → "Autoplay next episode". Off: the card still offers Play now, without a countdown. Not for playlists. */
    var autoplay = true

    private val episodes = EpisodeQueue()
    /** The next episode with its links fetched ahead of time. */
    private var prepared: Prepared? = null
    private var prefetchJob: Job? = null
    /** User tapped Cancel on the card: no autoplay for this file. */
    private var nextCancelled = false
    /** When the card appeared (elapsedRealtime), for its countdown; null = hidden. */
    var cardShownAt: Long? = null

    /** A queue item ready to play: its request, the YouTube video it came from (streams only), and where to start. */
    private data class Prepared(val episode: QueuedEpisode, val request: PlayRequest, val video: YouTubeVideo?, val resumeAtMs: Long = 0L)

    private val switcher = QueueSwitcher(
        scope = { s.scope },
        queue = episodes,
        prepare = ::prepareToSwitch,
        start = ::start,
        failed = { Toast.makeText(s.context, R.string.player_next_failed, Toast.LENGTH_LONG).show() },
        skipped = { Toast.makeText(s.context, R.string.yt_skipped_unavailable, Toast.LENGTH_SHORT).show() }
    )

    /** Switching files: the countdown and "ended" can both fire; only one may. */
    val switching get() = switcher.switching

    val hasNext get() = episodes.next.isNotEmpty()
    val hasPrevious get() = episodes.previous.isNotEmpty()
    /** A video playlist rather than a show's episodes. */
    val playlist get() = episodes.playlist

    /** The episodes after this one, nearest first (the watch page's list). */
    val upcoming: List<QueuedEpisode> get() = episodes.next.toList()

    /** The queue handed over with the file that starts ([UpNext.take]). */
    fun load(q: UpNext.Queue) = episodes.load(q)

    /** Prefetch near the end, then show the card and count down to the next episode. */
    fun update() {
        if (switching) return
        val p = s.player ?: return
        val next = episodes.next.firstOrNull()
        val duration = p.duration.takeIf { it != C.TIME_UNSET && it > 0 }
        if (next == null || duration == null || nextCancelled) return hideCard()
        val remaining = duration - p.currentPosition
        if (remaining <= PREFETCH_BEFORE_END_MS) prefetch(next)
        if (remaining > (if (playlist) PLAYLIST_CARD_BEFORE_END_MS else CARD_BEFORE_END_MS)) return hideCard() // e.g. seeked back
        val shownAt = cardShownAt ?: android.os.SystemClock.elapsedRealtime().also {
            cardShownAt = it
            s.host?.showNextCard(s.string(R.string.player_next, next.title))
        }
        if (playlist) {
            // Goes on when this one ends ([ended]); the card counts down to that, unless the sleep timer stops here.
            val left = ((remaining + 999) / 1000).toInt()
            s.host?.setNextCountdown(
                if (s.controls.sleepAtEnd || left <= 0) null else s.context.resources.getQuantityString(R.plurals.player_next_in, left, left)
            )
            return
        }
        if (!autoplay || s.controls.sleepAtEnd) {
            // Offer only: the user starts it with Play now (or the sleep timer stops here).
            s.host?.setNextCountdown(null)
            return
        }
        val left = ((COUNTDOWN_MS - (android.os.SystemClock.elapsedRealtime() - shownAt)) / 1000).toInt()
        if (left <= 0) {
            playNext()
        } else {
            s.host?.setNextCountdown(s.context.resources.getQuantityString(R.plurals.player_next_in, left, left))
        }
    }

    private fun hideCard() {
        cardShownAt = null
        s.host?.hideNextCard()
    }

    /** Cancel on the card (or Back while it shows): no autoplay for this file. */
    fun cancel() {
        nextCancelled = true
        hideCard()
    }

    /** The file played to the end: on to the next one, if autoplay (always, in a playlist) and the user didn't cancel. */
    fun ended() {
        if (switching) return
        if (continuesAtEnd(autoplay, playlist, episodes.next.isNotEmpty(), nextCancelled)) playNext()
    }

    /** Fetches the next episode's link and subtitles once, ahead of time. */
    private fun prefetch(episode: QueuedEpisode) {
        if (prefetchJob != null || prepared?.episode == episode) return
        prefetchJob = s.scope.launch {
            try {
                prepared = try {
                    prepare(episode)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null // looked up again when it's time to switch
                }
            } finally {
                prefetchJob = null
            }
        }
    }

    /** [episode] ready to play: the prefetched one if it is this, else looked up now; with where to start it. */
    private suspend fun prepareToSwitch(episode: QueuedEpisode): Prepared? {
        prefetchJob?.join()
        val ready = prepared?.takeIf { it.episode == episode } ?: prepare(episode)
        if (prepared?.episode == episode) prepared = null
        ready ?: return null
        val saved = s.positions.get(s.profileId, queueKey(ready.request))
        val at = saved?.let { Resume.resumeAt(it.positionMs, it.durationMs, it.finished) } ?: 0L
        return ready.copy(resumeAtMs = at)
    }

    private suspend fun prepare(episode: QueuedEpisode): Prepared? {
        episode.lazy?.let { lazy ->
            val resolved = s.videoPlaylist.resolve(lazy) ?: return null
            return Prepared(episode, resolved.request, resolved.video)
        }
        val item = episode.item
        val url = item.downloadUrl
            ?: (s.repository.resolveLink(item.provider, item.sourceRef) as? DataResult.Success)?.data?.url
            ?: return null
        val request = PlayRequest(
            uri = Uri.parse(url),
            title = episode.title,
            item = item,
            showKey = episode.showKey,
            subtitles = s.subtitleResolver.resolve(episode.subtitles)
        )
        return Prepared(episode, request, null)
    }

    /** Before leaving the file playing for another one: the card goes, the spot is saved, the player pauses. */
    private fun leaveCurrent(ended: Boolean) {
        hideCard()
        s.savePosition(ended = ended)
        s.scrobbleStopped(ended = ended)
        s.player?.pause()
    }

    /** After a pending switch was called off (Next then Previous before it started): carry on with this file. */
    private fun stayOnCurrent() {
        s.player?.play()
    }

    private fun after(step: QueueSwitcher.Step, ended: Boolean) {
        when (step) {
            QueueSwitcher.Step.STARTED -> leaveCurrent(ended)
            QueueSwitcher.Step.CANCELLED -> stayOnCurrent()
            QueueSwitcher.Step.MOVED, QueueSwitcher.Step.NONE -> Unit
        }
    }

    /**
     * Switches to the next episode in this same player: marks the current one watched, then plays the next
     * from its saved position (if any). Pressed again while the next one is still being looked up, it goes one
     * further and the earlier lookup is dropped.
     */
    fun playNext() = after(switcher.step(+1), ended = true)

    /** Back to the episode before this one, from where it was left (like [playNext], backwards). */
    fun playPrevious() = after(switcher.step(-1), ended = false)

    /** Jumps to the upcoming episode [itemId] (a tap in the watch page's list); the ones skipped over move behind this one. */
    fun jumpTo(itemId: String) {
        val index = episodes.next.indexOfFirst { it.item.id == itemId }
        if (index < 0) return
        after(switcher.go(index + 1), ended = false)
    }

    /** Plays [ready] (its episode is now the current one) in this same player. */
    private fun start(episode: QueuedEpisode, ready: Prepared) {
        prepared = null
        s.episodePlayer?.queueChanged()
        s.switchFile(ready.request, ready.video)
        nextCancelled = false
        s.player?.apply {
            setMediaItem(s.buildMediaItem(), ready.resumeAtMs)
            prepare()
            play()
        }
        s.updatePip()
    }

    private companion object {
        /** Fetch the next episode's links this long before the end. */
        const val PREFETCH_BEFORE_END_MS = 90_000L
        /** Show "Next: …" this long before the end (end credits). */
        const val CARD_BEFORE_END_MS = 30_000L
        /** In a playlist the card shows only near the very end: videos have no credits to skip. */
        const val PLAYLIST_CARD_BEFORE_END_MS = 10_000L
        /** The card counts down this long, then the next episode starts. */
        const val COUNTDOWN_MS = 10_000L
    }
}

/** At the end of a file: a show goes on to the next episode when "Autoplay next episode" is on, a playlist always; not after Cancel. */
internal fun continuesAtEnd(autoplay: Boolean, playlist: Boolean, hasNext: Boolean, cancelled: Boolean) =
    (autoplay || playlist) && hasNext && !cancelled

/**
 * The queue around the file playing: [next] and [previous] nearest first, and [current]. Positions are offsets
 * from the current file: 1 is the next one, -1 the previous one.
 */
internal class EpisodeQueue {
    val next = ArrayDeque<QueuedEpisode>()
    val previous = ArrayDeque<QueuedEpisode>()
    var current: QueuedEpisode? = null
        private set
    var playlist = false
        private set

    fun load(q: UpNext.Queue) {
        next.addAll(q.next)
        previous.addAll(q.previous)
        current = q.current
        playlist = q.playlist
    }

    /** The item [offset] away (1 = next, -1 = previous); null when there is none or [offset] is 0. */
    fun at(offset: Int): QueuedEpisode? = when {
        offset > 0 -> next.getOrNull(offset - 1)
        offset < 0 -> previous.getOrNull(-offset - 1)
        else -> null
    }

    /**
     * The item at [offset] becomes the current one. Going forward, the current one and those passed over move
     * behind it (nearest first), except those at offsets from [droppedFrom] on (unavailable: they leave the queue).
     * Going back, the current one and those passed over move ahead of it.
     */
    fun moveTo(offset: Int, droppedFrom: Int = offset) {
        require(at(offset) != null) { "no item at $offset" }
        if (offset > 0) {
            val passed = List(offset - 1) { next.removeFirst() }
            val target = next.removeFirst()
            current?.let { previous.addFirst(it) }
            passed.forEachIndexed { i, e -> if (i + 1 < droppedFrom) previous.addFirst(e) }
            current = target
        } else {
            val passed = List(-offset - 1) { previous.removeFirst() }
            val target = previous.removeFirst()
            current?.let { next.addFirst(it) }
            passed.forEach { next.addFirst(it) }
            current = target
        }
    }
}

/**
 * Moves through an [EpisodeQueue] one lookup at a time. A switch looks the target up first ([prepare], which may
 * take seconds for a stream) and only then changes the queue and [start]s it, so a lookup that is called off
 * leaves everything as it was. Asking again while one is pending replaces it: the old lookup is cancelled and its
 * result, should it still arrive, is ignored. In a playlist, up to [VideoPlaylist.MAX_SKIPS] unavailable items
 * going forward are passed over (they leave the queue). Everything runs on [scope]'s (main) thread.
 */
internal class QueueSwitcher<R : Any>(
    private val scope: () -> CoroutineScope,
    private val queue: EpisodeQueue,
    private val prepare: suspend (QueuedEpisode) -> R?,
    private val start: (QueuedEpisode, R) -> Unit,
    private val failed: () -> Unit,
    private val skipped: (Int) -> Unit
) {
    enum class Step {
        /** A switch began (nothing was pending): the caller leaves the current file. */
        STARTED,
        /** A pending switch was replaced by one to another item. */
        MOVED,
        /** A pending switch was called off: the current file stays. */
        CANCELLED,
        /** Nothing to do (no such item, or already going there). */
        NONE
    }

    private var job: Job? = null
    /** Bumped per switch: a lookup that comes back after being replaced sees another number and does nothing. */
    private var generation = 0
    /** The offset the pending switch goes to; meaningful only while [switching]. */
    var target = 0
        private set

    val switching get() = job?.isActive == true

    /** [delta] items on from where the pending switch goes (or from the current file). */
    fun step(delta: Int): Step = go((if (switching) target else 0) + delta)

    /** Switch to the item [offset] away from the current file (0: stay, calling off a pending switch). */
    fun go(offset: Int): Step {
        val pending = switching
        if (offset == 0) {
            if (!pending) return Step.NONE
            cancelPending()
            return Step.CANCELLED
        }
        if (queue.at(offset) == null) return Step.NONE
        if (pending && offset == target) return Step.NONE
        job?.cancel()
        target = offset
        val gen = ++generation
        val maxSkips = if (queue.playlist && offset > 0) VideoPlaylist.MAX_SKIPS else 0
        // Assigned before it runs, so [switching] is already true while it runs (the main dispatcher runs it at once).
        val launched = scope().launch(start = CoroutineStart.LAZY) { run(gen, offset, maxSkips) }
        job = launched
        launched.start()
        return if (pending) Step.MOVED else Step.STARTED
    }

    /** Calls off the pending switch, if any. */
    fun cancelPending() {
        generation++
        job?.cancel()
        job = null
        target = 0
    }

    private suspend fun run(gen: Int, offset: Int, maxSkips: Int) {
        val candidates = if (offset > 0) {
            generateSequence(offset) { it + 1 }.take(maxSkips + 1).mapNotNull { o -> queue.at(o)?.let { o to it } }.toList()
        } else {
            listOf(offset to queue.at(offset)!!)
        }
        val pick = firstPlayable(candidates, maxSkips) { (_, episode) -> prepare(episode) }
        coroutineContext.ensureActive()
        if (gen != generation) return // replaced while looking up
        target = 0
        if (pick == null) {
            failed()
            return
        }
        val (to, episode) = candidates[pick.index]
        queue.moveTo(to, droppedFrom = offset)
        start(episode, pick.value)
        if (pick.skipped > 0) skipped(pick.skipped)
    }
}
