package com.abhinavxt.debforge.player.session

import android.net.Uri
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.Player
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.domain.DataResult
import com.abhinavxt.debforge.domain.Resume
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.domain.YouTubeSearchResult
import com.abhinavxt.debforge.player.QueueSource
import com.abhinavxt.debforge.player.queuedFor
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
 * "Play all" always goes on at the end, and unavailable items are skipped.
 */
internal class VideoEpisodes(private val s: VideoSession) {

    /** Settings → "Autoplay next episode". Off: the card still offers Play now, without a countdown. Not for "Play all". */
    var autoplay = true
    /** Settings → "Autoplay related videos": whether a streamed video's related one starts when it ends. */
    var autoplayRelated = false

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
        skipped = { Toast.makeText(s.context, R.string.yt_skipped_unavailable, Toast.LENGTH_SHORT).show() },
        began = ::beginLeaving,
        leave = ::leaveCurrent,
        stay = ::stayOnCurrent
    )

    /** The file pauses while a switch is pending; one called off or failed puts play / pause back as it was. */
    private val held = HeldPlayback(
        playing = { s.player?.playWhenReady == true },
        pause = { s.player?.pause() },
        play = { s.player?.play() }
    )

    /** Switching files: the countdown and "ended" can both fire; only one may. */
    val switching get() = switcher.switching

    val hasNext get() = episodes.next.isNotEmpty()
    val hasPrevious get() = episodes.previous.isNotEmpty()
    private val autoplaysAtEnd get() = if (episodes.related) autoplayRelated else autoplay || episodes.alwaysGoesOn
    /**
     * Whether skipping a segment that reaches the end moves on: in a show's episodes always (the skip asks for the
     * next one); for YouTube and video playlists only where the end itself would ([ended], Cancel, the sleep timer).
     */
    val skipMayAdvance get() = hasNext &&
        (!(episodes.related || playlist) || autoplaysAtEnd && !nextCancelled && !s.controls.sleepAtEnd)
    /** Next takes a place in a full picture-in-picture window: YouTube videos and video playlists, not shows. */
    val nextTakesForward get() = episodes.related || playlist
    val relatedQueued get() = episodes.related
    /** A queue of its own (episodes, a playlist), not related videos. */
    val hasQueue get() = episodes.queued
    /** This file ended with nothing to go on to: related videos still being looked up may yet come. */
    private var endedWithoutNext = false
    /** A video playlist rather than a show's episodes. */
    val playlist get() = episodes.playlist

    /** The episodes after this one, nearest first (the watch page's list). */
    val upcoming: List<QueuedEpisode> get() = episodes.next.toList()

    /** The queue handed over with the file that starts ([UpNext.take]). */
    fun load(q: UpNext.Queue) = episodes.load(q)

    /**
     * The streamed video playing is [video] (null: not a stream with known details). Without a queue of its own, its
     * first related video not yet [played] is the next one.
     */
    fun offerRelated(video: YouTubeVideo?, played: Set<String>) {
        if (!episodes.loadRelated(relatedQueue(video?.related.orEmpty(), played))) return
        s.episodePlayer?.queueChanged()
        s.controls.hasNext = hasNext
        s.updatePip()
        if (endedWithoutNext && s.player.let { waitsAtEnd(it?.playbackState, it?.playWhenReady == true) }) ended()
    }

    /** Prefetch near the end, then show the card and count down to the next episode. */
    fun update() {
        if (switching) return
        val p = s.player ?: return
        val next = episodes.next.firstOrNull()
        val duration = p.duration.takeIf { it != C.TIME_UNSET && it > 0 }
        if (next == null || duration == null || nextCancelled || episodes.related && !autoplayRelated) return hideCard()
        val remaining = duration - p.currentPosition
        val atEnd = playlist || episodes.related // nothing to skip: these go on when the video ends
        if (remaining <= PREFETCH_BEFORE_END_MS) prefetch(next)
        if (remaining > (if (atEnd) PLAYLIST_CARD_BEFORE_END_MS else CARD_BEFORE_END_MS)) return hideCard() // e.g. seeked back
        val shownAt = cardShownAt ?: android.os.SystemClock.elapsedRealtime().also {
            cardShownAt = it
            s.host?.showNextCard(s.string(R.string.player_next, next.title))
        }
        if (atEnd) {
            // Goes on when this one ends ([ended]); the card counts down to that, unless the sleep timer stops here.
            val left = ((remaining + 999) / 1000).toInt()
            s.host?.setNextCountdown(
                if (s.controls.sleepAtEnd || left <= 0 || !autoplaysAtEnd) null else s.context.resources.getQuantityString(R.plurals.player_next_in, left, left)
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
        endedWithoutNext = !hasNext
        val on = if (episodes.related) autoplayRelated else autoplay
        if (continuesAtEnd(on, episodes.alwaysGoesOn, hasNext, nextCancelled)) playNext()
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

    /** A switch began: the card goes and the file pauses while the next one is looked up. Nothing is saved yet. */
    private fun beginLeaving() {
        s.moves++
        hideCard()
        held.hold()
    }

    /**
     * The next file is ready and about to start: the current one's spot is saved (at its end when [ended]), with
     * history and Trakt. Only now, so a switch that is called off or fails leaves all that untouched.
     */
    private fun leaveCurrent(ended: Boolean) {
        // Next on a single video is not watching it through: its resume point stays, as with a tap on another.
        val watched = ended && !episodes.related
        s.savePosition(ended = watched, orReleased = true)
        s.scrobbleStopped(ended = watched)
    }

    /**
     * The switch failed, or was called off (in a playlist, a step or jump back to the current file while its lookup
     * is pending): carry on as before it began.
     */
    private fun stayOnCurrent() = held.release()

    /**
     * Switches to the next episode in this same player: marks the current one watched, then plays the next
     * from its saved position (if any). Pressed again while the next one is still being looked up: ignored for a
     * show; in a playlist it goes one further (at most) and the earlier lookup is dropped.
     */
    fun playNext() { switcher.step(+1) }

    /** Back to the episode before this one, from where it was left (like [playNext], backwards). */
    fun playPrevious() { switcher.step(-1) }

    /**
     * Jumps to the upcoming episode [key] ([upcomingKeys]: a tap in the watch page's list); the ones skipped over move
     * behind this one.
     */
    fun jumpTo(key: String) {
        val index = upcomingKeys(episodes.next).indexOf(key)
        if (index < 0) return
        switcher.go(index + 1, ended = false)
    }

    /** Plays [ready] (its episode is now the current one) in this same player. */
    private fun start(episode: QueuedEpisode, ready: Prepared) {
        prepared = null
        endedWithoutNext = false
        s.episodePlayer?.queueChanged()
        s.switchFile(ready.request, ready.video)
        nextCancelled = false
        if (s.player == null) s.switchedWithoutPlayer(ready.resumeAtMs)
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

/** Pauses the file for a pending switch ([hold]) and, should it stay, plays it again only if it was playing ([release]). */
internal class HeldPlayback(private val playing: () -> Boolean, private val pause: () -> Unit, private val play: () -> Unit) {
    private var wasPlaying = false

    fun hold() {
        wasPlaying = playing()
        pause()
    }

    fun release() {
        if (wasPlaying) play()
        wasPlaying = false
    }
}

/**
 * One key per entry of [upcoming] to pick it by: its item id, numbered from the second time on, as a playlist can hold
 * the same video twice.
 */
internal fun upcomingKeys(upcoming: List<QueuedEpisode>): List<String> {
    val seen = HashMap<String, Int>()
    return upcoming.map {
        val n = seen.merge(it.item.id, 1, Int::plus)!!
        if (n == 1) it.item.id else "${it.item.id}#$n"
    }
}

/** What can follow a streamed video: its [related] ones not [played] yet (live streams never), the first one first. */
internal fun relatedQueue(related: List<YouTubeSearchResult>, played: Set<String>): List<QueuedEpisode> =
    related.mapNotNull { r ->
        val id = YouTubeLinks.videoId(r.url)?.takeIf { r.durationSec > 0 && it !in played } ?: return@mapNotNull null
        queuedFor(QueueSource.YouTube(id, r.title, r.channel, r.durationSec.toInt()))
    }.distinctBy { it.item.id }.take(VideoPlaylist.MAX_SKIPS + 1) // the spares stand in for unavailable ones

/** At the end of a file: a show goes on to the next episode when "Autoplay next episode" is on, a playlist always; not after Cancel. */
internal fun continuesAtEnd(autoplay: Boolean, playlist: Boolean, hasNext: Boolean, cancelled: Boolean) =
    (autoplay || playlist) && hasNext && !cancelled

/**
 * Whether a video that ended may still go on by itself when its next one is found late: not once it was sought back,
 * paused (sleep timer, headphones unplugged) or its player released (screen locked, app left; [state] null).
 */
internal fun waitsAtEnd(state: Int?, playWhenReady: Boolean): Boolean = state == Player.STATE_ENDED && playWhenReady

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
    /** A playlist that goes on whatever the autoplay setting says. */
    var alwaysGoesOn = false
        private set
    /** [next] holds videos related to the one playing, not a queue it was opened with. */
    var related = false
        private set
    /** A queue of its own: a playlist, or files around this one. A download on its own has only [current]. */
    val queued get() = !related && (playlist || next.isNotEmpty() || previous.isNotEmpty())

    /** [items] as what follows the video playing, unless it has a queue of its own (then false). */
    fun loadRelated(items: List<QueuedEpisode>): Boolean {
        if (queued) return false
        current = null
        previous.clear()
        next.clear()
        next.addAll(items)
        related = items.isNotEmpty()
        return true
    }

    fun load(q: UpNext.Queue) {
        next.addAll(q.next)
        previous.addAll(q.previous)
        current = q.current
        playlist = q.playlist
        alwaysGoesOn = q.playlist && !q.followsAutoplay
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
 * leaves everything as it was. In a playlist, up to [VideoPlaylist.MAX_SKIPS] unavailable items going forward are
 * passed over (they leave the queue). Everything runs on [scope]'s (main) thread.
 *
 * Presses while a switch is pending: in a show's episodes they are ignored (a held or double-pressed Next on a
 * TV remote must not skip several episodes during a slow lookup). In a playlist a step replaces the pending
 * switch, at most one item past where the first press was going; stepping back to the current file calls it off.
 * A replaced lookup is cancelled and its result, should it still arrive, is ignored.
 *
 * The caller hears, in this order: [began] when a switch begins (synchronously, before any lookup can finish),
 * then either [leave] right before the queue moves and [start] runs (the target is ready; the current file is
 * still the one playing), or [stay] when the switch was called off or failed (the current file carries on).
 */
internal class QueueSwitcher<R : Any>(
    private val scope: () -> CoroutineScope,
    private val queue: EpisodeQueue,
    private val prepare: suspend (QueuedEpisode) -> R?,
    private val start: (QueuedEpisode, R) -> Unit,
    private val failed: () -> Unit,
    private val skipped: (Int) -> Unit,
    private val began: () -> Unit = {},
    /** [ended]: the current file counts as played to the end (went forward with Next or at its end). */
    private val leave: (ended: Boolean) -> Unit = {},
    private val stay: () -> Unit = {}
) {
    enum class Step {
        /** A switch began (nothing was pending). */
        STARTED,
        /** A pending switch was replaced by one to another item. */
        MOVED,
        /** A pending switch was called off: the current file stays. */
        CANCELLED,
        /** Nothing to do (no such item, already going there, or a press ignored while switching). */
        NONE
    }

    private var job: Job? = null
    /** Bumped per switch: a lookup that comes back after being replaced sees another number and does nothing. */
    private var generation = 0
    /** The offset the pending switch goes to; meaningful only while [switching]. */
    var target = 0
        private set
    /** Where the switch was going when it began: steps while it is pending stay within one of it. */
    private var firstTarget = 0
    /** Whether the pending switch leaves the current file as played to the end. */
    private var pendingEnded = false

    val switching get() = job?.isActive == true

    /**
     * [delta] items on from where the pending switch goes (or from the current file). Going forward counts the
     * current file as played to the end ([leave]'s ended); going back does not.
     */
    fun step(delta: Int): Step {
        if (!switching) return switchTo(delta, ended = delta > 0, stepping = true)
        if (!queue.playlist) return Step.NONE
        val offset = target + delta
        if (offset != 0 && kotlin.math.abs(offset - firstTarget) > 1) return Step.NONE
        return switchTo(offset, ended = offset > 0, stepping = true)
    }

    /**
     * Switch to the item [offset] away from the current file (0: stay, calling off a pending switch). Ignored while
     * a switch is pending in a show's episodes. [ended]: see [leave].
     */
    fun go(offset: Int, ended: Boolean = false): Step = switchTo(offset, ended, stepping = false)

    /** [stepping]: from [step], whose cap counts from the first press; a direct [go] (a tap on an item) starts it anew. */
    private fun switchTo(offset: Int, ended: Boolean, stepping: Boolean): Step {
        val pending = switching
        if (pending && !queue.playlist) return Step.NONE
        if (offset == 0) {
            if (!pending) return Step.NONE
            cancelPending()
            stay()
            return Step.CANCELLED
        }
        if (queue.at(offset) == null) return Step.NONE
        if (pending && offset == target) return Step.NONE
        job?.cancel()
        target = offset
        pendingEnded = ended
        if (!pending || !stepping) firstTarget = offset
        if (!pending) {
            began() // before the lookup is launched: it may finish (and start the new item) before launch returns
        }
        val gen = ++generation
        val maxSkips = if ((queue.playlist || queue.related) && offset > 0) VideoPlaylist.MAX_SKIPS else 0
        // Assigned before it runs, so [switching] is already true while it runs (the main dispatcher runs it at once).
        val launched = scope().launch(start = CoroutineStart.LAZY) { run(gen, offset, maxSkips) }
        job = launched
        launched.start()
        return if (pending) Step.MOVED else Step.STARTED
    }

    /** Calls off the pending switch, if any (without [stay]: for the player going away). */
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
            stay()
            failed()
            return
        }
        val (to, episode) = candidates[pick.index]
        leave(pendingEnded) // the current file is still the one playing: its bookkeeping cannot touch the new one
        queue.moveTo(to, droppedFrom = offset)
        start(episode, pick.value)
        if (pick.skipped > 0) skipped(pick.skipped)
    }
}
