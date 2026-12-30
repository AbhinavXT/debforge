package com.abhinavxt.debforge.player.session

import com.abhinavxt.debforge.domain.DownloadItem
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.player.LazySource
import com.abhinavxt.debforge.player.QueuedEpisode
import com.abhinavxt.debforge.player.UpNext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueSwitcherTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After fun tearDown() = scope.cancel()

    private fun ep(id: String, lazy: Boolean = false) = QueuedEpisode(
        item = DownloadItem(id, ProviderId.DIRECT, "$id.mkv", "ref:$id", "file:///$id.mkv", "", 0, 1, null),
        title = id,
        showKey = if (lazy) null else "show",
        subtitles = emptyList(),
        lazy = if (lazy) LazySource.YouTube(id) else null
    )

    private fun queue(cur: String, next: List<String>, prev: List<String> = emptyList(), playlist: Boolean = false) = EpisodeQueue().apply {
        load(UpNext.Queue(ep(cur, playlist), next.map { ep(it, playlist) }, prev.map { ep(it, playlist) }, playlist))
    }

    private fun EpisodeQueue.ids() = Triple(previous.map { it.item.id }, current?.item?.id, next.map { it.item.id })

    private class Recorder {
        val started = mutableListOf<String>()
        var failed = 0
        val skipped = mutableListOf<Int>()
        /** began / leave:<ended> / start:<id> / stay, in the order they were heard. */
        val events = mutableListOf<String>()
    }

    private fun switcher(q: EpisodeQueue, r: Recorder, prepare: suspend (QueuedEpisode) -> String?) = QueueSwitcher(
        scope = { scope },
        queue = q,
        prepare = prepare,
        start = { e, v ->
            assertEquals(e.item.id, v)
            assertEquals("the queue moved after leave", v, q.current?.item?.id)
            r.started += v
            r.events += "start:$v"
        },
        failed = { r.failed++ },
        skipped = { r.skipped += it },
        began = { r.events += "began" },
        leave = { ended ->
            // The file being left is still the current one: its bookkeeping cannot touch the new item.
            r.events += "leave:$ended@${q.current?.item?.id}"
        },
        stay = { r.events += "stay" }
    )

    @Test fun theSecondCopyOfAVideoIsItsOwnPick() {
        val next = listOf(ep("a"), ep("b"), ep("a"), ep("a"))
        assertEquals(listOf("a", "b", "a#2", "a#3"), upcomingKeys(next))
        assertEquals(2, upcomingKeys(next).indexOf("a#2"))
    }

    // --- local episode queues: as before ---

    @Test fun nextMovesCurrentBehindAndPlaysTheNext() {
        val q = queue("e2", listOf("e3", "e4"), listOf("e1"))
        val r = Recorder()
        val sw = switcher(q, r) { it.item.id }
        assertEquals(QueueSwitcher.Step.STARTED, sw.step(+1))
        assertEquals(listOf("e3"), r.started)
        assertEquals(Triple(listOf("e2", "e1"), "e3", listOf("e4")), q.ids())
        assertFalse(sw.switching)
    }

    @Test fun previousMovesCurrentAhead() {
        val q = queue("e2", listOf("e3"), listOf("e1", "e0"))
        val r = Recorder()
        val sw = switcher(q, r) { it.item.id }
        assertEquals(QueueSwitcher.Step.STARTED, sw.step(-1))
        assertEquals(listOf("e1"), r.started)
        assertEquals(Triple(listOf("e0"), "e1", listOf("e2", "e3")), q.ids())
    }

    @Test fun jumpPutsThePassedOnesBehindNearestFirst() {
        val q = queue("e1", listOf("e2", "e3", "e4", "e5"))
        val r = Recorder()
        val sw = switcher(q, r) { it.item.id }
        sw.go(3)
        assertEquals(listOf("e4"), r.started)
        assertEquals(Triple(listOf("e3", "e2", "e1"), "e4", listOf("e5")), q.ids())
    }

    @Test fun episodeThatFailsIsNotSkippedAndNothingMoves() {
        val q = queue("e1", listOf("e2", "e3"))
        val r = Recorder()
        val sw = switcher(q, r) { if (it.item.id == "e2") null else it.item.id }
        sw.step(+1)
        assertEquals(1, r.failed)
        assertTrue(r.started.isEmpty())
        assertEquals(Triple(emptyList<String>(), "e1", listOf("e2", "e3")), q.ids())
    }

    @Test fun nothingAheadOrBehindDoesNothing() {
        val q = queue("e1", emptyList())
        val sw = switcher(q, Recorder()) { it.item.id }
        assertEquals(QueueSwitcher.Step.NONE, sw.step(+1))
        assertEquals(QueueSwitcher.Step.NONE, sw.step(-1))
        assertEquals(QueueSwitcher.Step.NONE, sw.go(0))
    }

    @Test fun showsContinueOnlyWithAutoplayButPlaylistsAlways() {
        assertTrue(continuesAtEnd(autoplay = true, playlist = false, hasNext = true, cancelled = false))
        assertFalse(continuesAtEnd(autoplay = false, playlist = false, hasNext = true, cancelled = false))
        assertTrue(continuesAtEnd(autoplay = false, playlist = true, hasNext = true, cancelled = false))
        assertFalse(continuesAtEnd(autoplay = true, playlist = true, hasNext = true, cancelled = true))
        assertFalse(continuesAtEnd(autoplay = true, playlist = true, hasNext = false, cancelled = false))
    }

    // --- quick presses: a stale lookup never starts ---

    @Test fun secondNextWhileLookingUpDropsTheFirstLookup() {
        val q = queue("v1", listOf("v2", "v3", "v4"), playlist = true)
        val r = Recorder()
        val waits = mapOf("v2" to CompletableDeferred<String?>(), "v3" to CompletableDeferred<String?>())
        val sw = switcher(q, r) { waits.getValue(it.item.id).await() }
        assertEquals(QueueSwitcher.Step.STARTED, sw.step(+1))
        assertTrue(sw.switching)
        assertEquals(QueueSwitcher.Step.MOVED, sw.step(+1))
        assertEquals(2, sw.target)
        waits.getValue("v2").complete("v2") // the dropped lookup comes back: ignored
        assertTrue(r.started.isEmpty())
        waits.getValue("v3").complete("v3")
        assertEquals(listOf("v3"), r.started)
        // Passed over by the user (not unavailable): kept behind.
        assertEquals(Triple(listOf("v2", "v1"), "v3", listOf("v4")), q.ids())
        assertFalse(sw.switching)
    }

    @Test fun lookupThatIgnoresCancellationStillCannotStartTheWrongItem() {
        val q = queue("v1", listOf("v2", "v3"), playlist = true)
        val r = Recorder()
        val waits = mapOf("v2" to CompletableDeferred<String?>(), "v3" to CompletableDeferred<String?>())
        val sw = switcher(q, r) { withContext(NonCancellable) { waits.getValue(it.item.id).await() } }
        sw.step(+1)
        sw.step(+1)
        waits.getValue("v2").complete("v2")
        assertTrue(r.started.isEmpty())
        assertEquals(Triple(emptyList<String>(), "v1", listOf("v2", "v3")), q.ids())
        waits.getValue("v3").complete("v3")
        assertEquals(listOf("v3"), r.started)
    }

    @Test fun nextThenPreviousCallsOffTheSwitch() {
        val q = queue("v1", listOf("v2"), listOf("v0"), playlist = true)
        val r = Recorder()
        val wait = CompletableDeferred<String?>()
        val sw = switcher(q, r) { wait.await() }
        sw.step(+1)
        assertEquals(QueueSwitcher.Step.CANCELLED, sw.step(-1))
        assertFalse(sw.switching)
        wait.complete("v2")
        assertTrue(r.started.isEmpty())
        assertEquals(Triple(listOf("v0"), "v1", listOf("v2")), q.ids())
    }

    @Test fun nextWhileGoingBackGoesLessFarBack() {
        val q = queue("v3", emptyList(), listOf("v2", "v1"), playlist = true)
        val r = Recorder()
        val waits = mapOf("v1" to CompletableDeferred<String?>(), "v2" to CompletableDeferred<String?>())
        val sw = switcher(q, r) { waits.getValue(it.item.id).await() }
        sw.step(-1)
        sw.step(-1)
        assertEquals(-2, sw.target)
        assertEquals(QueueSwitcher.Step.MOVED, sw.step(+1))
        waits.getValue("v1").complete("v1")
        waits.getValue("v2").complete("v2")
        assertEquals(listOf("v2"), r.started)
        assertEquals(Triple(listOf("v1"), "v2", listOf("v3")), q.ids())
    }

    // --- playlists: unavailable videos are skipped ---

    @Test fun playlistSkipsUnavailableAndDropsThem() {
        val q = queue("v1", listOf("v2", "v3", "v4", "v5"), playlist = true)
        val r = Recorder()
        val sw = switcher(q, r) { if (it.item.id in setOf("v2", "v3")) null else it.item.id }
        sw.step(+1)
        assertEquals(listOf("v4"), r.started)
        assertEquals(listOf(2), r.skipped)
        assertEquals(Triple(listOf("v1"), "v4", listOf("v5")), q.ids())
    }

    @Test fun playlistSkipsAtMostThreeThenStops() {
        val q = queue("v1", listOf("v2", "v3", "v4", "v5", "v6"), playlist = true)
        val r = Recorder()
        val tried = mutableListOf<String>()
        val sw = switcher(q, r) { tried += it.item.id; if (it.item.id == "v6") "v6" else null }
        sw.step(+1)
        assertEquals(listOf("v2", "v3", "v4", "v5"), tried)
        assertEquals(1, r.failed)
        assertTrue(r.started.isEmpty())
        assertEquals(Triple(emptyList<String>(), "v1", listOf("v2", "v3", "v4", "v5", "v6")), q.ids())
    }

    @Test fun playlistThreeUnavailableThenOneThatPlays() {
        val q = queue("v1", listOf("v2", "v3", "v4", "v5"), playlist = true)
        val r = Recorder()
        val sw = switcher(q, r) { if (it.item.id == "v5") "v5" else null }
        sw.step(+1)
        assertEquals(listOf("v5"), r.started)
        assertEquals(listOf(3), r.skipped)
        assertEquals(Triple(listOf("v1"), "v5", emptyList<String>()), q.ids())
    }

    @Test fun playlistErrorCountsAsUnavailable() {
        val q = queue("v1", listOf("v2", "v3"), playlist = true)
        val r = Recorder()
        val sw = switcher(q, r) { if (it.item.id == "v2") error("gone") else it.item.id }
        sw.step(+1)
        assertEquals(listOf("v3"), r.started)
    }

    @Test fun jumpInPlaylistKeepsThePassedOnesButDropsTheUnavailable() {
        val q = queue("v1", listOf("v2", "v3", "v4", "v5"), playlist = true)
        val r = Recorder()
        val sw = switcher(q, r) { if (it.item.id == "v3") null else it.item.id }
        sw.go(2) // tap v3: unavailable, so v4
        assertEquals(listOf("v4"), r.started)
        assertEquals(Triple(listOf("v2", "v1"), "v4", listOf("v5")), q.ids())
    }

    @Test fun goingBackInPlaylistDoesNotSkip() {
        val q = queue("v3", emptyList(), listOf("v2", "v1"), playlist = true)
        val r = Recorder()
        val sw = switcher(q, r) { if (it.item.id == "v2") null else it.item.id }
        sw.step(-1)
        assertEquals(1, r.failed)
        assertTrue(r.started.isEmpty())
    }

    // --- leaving the current file: only once the next one really starts ---

    @Test fun nextThatResolvesAtOnceLeavesTheCurrentFileBeforeStartingTheNext() {
        val q = queue("e1", listOf("e2"))
        val r = Recorder()
        val sw = switcher(q, r) { it.item.id } // no suspension: done before step() returns
        assertEquals(QueueSwitcher.Step.STARTED, sw.step(+1))
        assertEquals(listOf("began", "leave:true@e1", "start:e2"), r.events)
    }

    @Test fun previousAndJumpLeaveTheCurrentFileUnfinished() {
        val q = queue("e2", listOf("e3", "e4"), listOf("e1"))
        val r = Recorder()
        val sw = switcher(q, r) { it.item.id }
        sw.step(-1)
        assertEquals(listOf("began", "leave:false@e2", "start:e1"), r.events)
        r.events.clear()
        sw.go(2) // e1 -> tap e3
        assertEquals(listOf("began", "leave:false@e1", "start:e3"), r.events)
    }

    @Test fun nextLeavesTheFileOnlyOnceTheLookupIsDone() {
        val q = queue("v1", listOf("v2"), playlist = true)
        val r = Recorder()
        val wait = CompletableDeferred<String?>()
        val sw = switcher(q, r) { wait.await() }
        sw.step(+1)
        assertEquals(listOf("began"), r.events) // nothing saved, scrobbled or recorded while looking up
        wait.complete("v2")
        assertEquals(listOf("began", "leave:true@v1", "start:v2"), r.events)
    }

    @Test fun calledOffSwitchNeverLeavesTheCurrentFile() {
        val q = queue("v1", listOf("v2"), listOf("v0"), playlist = true)
        val r = Recorder()
        val wait = CompletableDeferred<String?>()
        val sw = switcher(q, r) { wait.await() }
        sw.step(+1)
        assertEquals(QueueSwitcher.Step.CANCELLED, sw.step(-1))
        wait.complete("v2")
        assertEquals(listOf("began", "stay"), r.events)
    }

    @Test fun failedSwitchStaysWithoutLeaving() {
        val q = queue("e1", listOf("e2"))
        val r = Recorder()
        val sw = switcher(q, r) { null }
        sw.step(+1)
        assertEquals(listOf("began", "stay"), r.events)
        assertEquals(1, r.failed)
    }

    @Test fun twoBackStepsInPlaylistLeaveTheFileUnfinished() {
        val q = queue("v3", listOf("v4"), listOf("v2", "v1"), playlist = true)
        val r = Recorder()
        val waits = mapOf("v1" to CompletableDeferred<String?>(), "v2" to CompletableDeferred<String?>())
        val sw = switcher(q, r) { waits.getValue(it.item.id).await() }
        sw.step(-1)
        sw.step(-1)
        waits.getValue("v2").complete("v2")
        waits.getValue("v1").complete("v1")
        assertEquals(listOf("began", "leave:false@v3", "start:v1"), r.events)
    }

    // --- presses while switching ---

    @Test fun episodeQueueIgnoresPressesWhileSwitching() {
        val q = queue("e2", listOf("e3", "e4", "e5"), listOf("e1"))
        val r = Recorder()
        val wait = CompletableDeferred<String?>()
        val sw = switcher(q, r) { wait.await() }
        assertEquals(QueueSwitcher.Step.STARTED, sw.step(+1))
        assertEquals(QueueSwitcher.Step.NONE, sw.step(+1)) // a held / double-pressed Next
        assertEquals(QueueSwitcher.Step.NONE, sw.step(+1))
        assertEquals(QueueSwitcher.Step.NONE, sw.step(-1))
        assertEquals(QueueSwitcher.Step.NONE, sw.go(3))
        assertEquals(1, sw.target)
        wait.complete("e3")
        assertEquals(listOf("e3"), r.started)
        assertEquals(Triple(listOf("e2", "e1"), "e3", listOf("e4", "e5")), q.ids())
        assertEquals(listOf("began", "leave:true@e2", "start:e3"), r.events)
    }

    @Test fun playlistStepsAtMostOneFurtherWhileSwitching() {
        val q = queue("v1", listOf("v2", "v3", "v4", "v5"), playlist = true)
        val r = Recorder()
        val waits = (2..5).associate { "v$it" to CompletableDeferred<String?>() }
        val sw = switcher(q, r) { waits.getValue(it.item.id).await() }
        assertEquals(QueueSwitcher.Step.STARTED, sw.step(+1))
        assertEquals(QueueSwitcher.Step.MOVED, sw.step(+1))
        assertEquals(QueueSwitcher.Step.NONE, sw.step(+1))
        assertEquals(QueueSwitcher.Step.NONE, sw.step(+1))
        assertEquals(2, sw.target)
        waits.getValue("v3").complete("v3")
        assertEquals(listOf("v3"), r.started)
        assertEquals(listOf("began", "leave:true@v1", "start:v3"), r.events)
    }

    @Test fun playlistBackStepsAreCappedToo() {
        val q = queue("v4", emptyList(), listOf("v3", "v2", "v1"), playlist = true)
        val r = Recorder()
        val sw = switcher(q, r) { CompletableDeferred<String?>().await() }
        sw.step(-1)
        assertEquals(QueueSwitcher.Step.MOVED, sw.step(-1))
        assertEquals(QueueSwitcher.Step.NONE, sw.step(-1))
        assertEquals(-2, sw.target)
    }

    @Test fun heldPlaybackPutsBackPlayOrPause() {
        var playing = true
        val held = HeldPlayback(playing = { playing }, pause = { playing = false }, play = { playing = true })
        held.hold()
        assertFalse(playing)
        held.release()
        assertTrue(playing) // was playing: plays again

        playing = false
        held.hold()
        held.release()
        assertFalse(playing) // a paused video stays paused when the switch is called off
    }

    @Test fun aTappedPlaylistVideoGoesOnOnlyWithAutoplayOnButPlayAllAlways() {
        val tapped = EpisodeQueue().apply { load(UpNext.Queue(playlist = true, followsAutoplay = true)) }
        val all = EpisodeQueue().apply { load(UpNext.Queue(playlist = true)) }
        assertTrue(tapped.playlist) // Next / Previous and skipping stay
        assertFalse(continuesAtEnd(autoplay = false, playlist = tapped.alwaysGoesOn, hasNext = true, cancelled = false))
        assertTrue(continuesAtEnd(autoplay = true, playlist = tapped.alwaysGoesOn, hasNext = true, cancelled = false))
        assertTrue(continuesAtEnd(autoplay = false, playlist = all.alwaysGoesOn, hasNext = true, cancelled = false))
    }
}
