package com.abhinavxt.debforge.download

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.domain.DownloadProgress
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.ProviderId
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

private fun row(id: String, youTube: Boolean = true, size: Long = 100, at: Long = 0) = DownloadEntity(
    id = id, provider = ProviderId.DIRECT, filename = "$id.mp4", sourceRef = if (youTube) "yt:$id:137:140" else "http://x/$id",
    downloadUrl = "u", host = "h", filesize = size, chunksAllowed = 1, state = DownloadState.QUEUED, createdAt = at
)

class ParallelRulesTest {
    @Test fun onlyYouTubeFilesShare() {
        val yt = row("a")
        val other = row("d", youTube = false)
        assertTrue(canJoin(other, emptyList(), 3))
        assertTrue(canJoin(yt, listOf(row("b"), row("c")), 3))
        assertFalse(canJoin(yt, listOf(row("b"), row("c"), row("e")), 3))
        assertFalse(canJoin(yt, listOf(other), 3))
        assertFalse(canJoin(other, listOf(yt), 3))
        assertFalse(canJoin(yt, listOf(row("b")), 1))
    }

    private fun progress(done: Long, total: Long, speed: Long = 10, finishing: Boolean = false, wait: Int? = null) =
        DownloadProgress("a", done, total, speed, DownloadState.DOWNLOADING, wait, finishing)

    @Test fun combinedSumsKnownSizesAndSpeed() {
        val n = DownloadNotifications
        assertNull(n.combined(emptyList()))
        val one = progress(1, 2)
        assertEquals(one, n.combined(listOf(one)))
        val all = n.combined(listOf(progress(10, 100), progress(30, 100), progress(5, 0)))!!
        assertEquals(40L, all.bytesDownloaded)
        // One size is unknown, so the total is too.
        assertEquals(0L, all.totalBytes)
        assertEquals(30L, all.bytesPerSecond)
        assertEquals(200L, n.combined(listOf(progress(10, 100), progress(30, 100)))!!.totalBytes)
    }

    @Test fun combinedHasNoTotalWhileAFileIsUnaccountedFor() {
        val n = DownloadNotifications
        val done = progress(100, 100)
        assertEquals(0L, n.combined(listOf(done), missing = true)!!.totalBytes)
        assertEquals(0L, n.combined(listOf(done, done), missing = true)!!.totalBytes)
        assertEquals(100L, n.combined(listOf(done))!!.totalBytes)
    }

    @Test fun combinedSaysFinishingOrWaitingOnlyWhenAllDo() {
        val n = DownloadNotifications
        val mixed = n.combined(listOf(progress(1, 2, finishing = true), progress(1, 2, wait = 7)))!!
        assertFalse(mixed.finishing)
        assertNull(mixed.waitingReasonRes)
        assertTrue(n.combined(listOf(progress(1, 2, finishing = true), progress(1, 2, finishing = true)))!!.finishing)
        assertEquals(7, n.combined(listOf(progress(1, 2, wait = 7), progress(1, 2, wait = 7)))!!.waitingReasonRes)
    }
}

/** The runner against a real database, with the engine replaced: each file runs until the test ends it. */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class ParallelRunnerTest {
    @get:Rule val hilt = HiltAndroidRule(this)

    @Test fun anUnknownTotalShowsNoPercent() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val n = DownloadNotifications.ongoing(app, DownloadProgress("a", 100, 0, 2048, DownloadState.DOWNLOADING), "2 downloading")
        assertEquals("2 KB/s", n.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString())
        assertTrue(n.extras.getBoolean(android.app.Notification.EXTRA_PROGRESS_INDETERMINATE))
    }
    @Inject lateinit var runner: DownloadQueueRunner
    @Inject lateinit var dao: DownloadDao
    @Inject lateinit var settings: SettingsStore

    private val outcomes = ConcurrentHashMap<String, CompletableDeferred<DownloadOutcome>>()
    /** A file listed here stays in its cancellation cleanup until released. */
    private val cleanups = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val started = Collections.synchronizedList(mutableListOf<String>())
    private val inEngine = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var peak = 0
    private val causes = Collections.synchronizedList(mutableListOf<DownloadQueueRunner.StopCause>())
    private lateinit var session: DownloadQueueRunner.Session

    @Before fun setUp() {
        hilt.inject()
        DownloadFiles.init(ApplicationProvider.getApplicationContext<Context>())
        runner.maxFiles = 3
        runner.download = { e ->
            val end = outcomes.getOrPut(e.id) { CompletableDeferred() }
            started += e.id
            inEngine += e.id
            synchronized(started) { peak = maxOf(peak, inEngine.size) }
            try {
                end.await().also { if (it is DownloadOutcome.Success) dao.updateState(e.id, DownloadState.COMPLETED) }
            } finally {
                inEngine -= e.id
                outcomes.remove(e.id, end)
                cleanups[e.id]?.let { withContext(NonCancellable) { it.await() } }
            }
        }
    }

    @After fun tearDown() {
        cleanups.values.forEach { it.complete(Unit) }
        if (::session.isInitialized) {
            runner.stop(session)
            await("runner wound down") { session.loop!!.isCompleted }
        }
        runBlocking { settings.setStorageLimitGb(0) }
    }

    private fun await(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) {
            check(System.currentTimeMillis() < end) { "Timed out waiting for $what; started=$started" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun add(vararg rows: DownloadEntity) = runBlocking { rows.forEachIndexed { i, r -> dao.upsert(r.copy(createdAt = r.createdAt + i)) } }
    private fun state(id: String) = runBlocking { dao.getById(id)?.state }
    private fun activeIds() = runner.active.value.map { it.id }
    private fun start() { session = runner.start { causes += it }!! }
    private fun running(vararg ids: String) = await("running ${ids.toList()}") { inEngine == ids.toSet() }
    private fun end(id: String, outcome: DownloadOutcome = DownloadOutcome.Success) = outcomes.getValue(id).complete(outcome)
    private fun idle() = await("idle") { causes.isNotEmpty() }

    /** Returns once the waiting loop has taken a whole turn after this call. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun lookedAgain() = repeat(2) {
        assertTrue(runner.offerWork())
        await("loop looked") { session.wake.isEmpty }
    }

    @Test fun threeAtATimeEachOnceAndAFinishedOneMakesRoom() {
        add(row("a"), row("b"), row("c"), row("d"), row("e"))
        start()
        running("a", "b", "c")
        assertEquals(listOf("a", "b", "c"), activeIds())
        end("b")
        running("a", "c", "d")
        end("a"); end("c")
        running("d", "e")
        end("d"); end("e")
        idle()
        assertEquals(listOf("a", "b", "c", "d", "e"), started.sorted())
        assertEquals(3, peak)
        assertEquals(listOf(DownloadQueueRunner.StopCause.QUEUE_EMPTY), causes)
        assertTrue(activeIds().isEmpty())
    }

    @Test fun anyOtherFileRunsAloneAndInOrder() {
        add(row("a"), row("d", youTube = false), row("b"))
        start()
        running("a")
        end("a")
        running("d")
        end("d")
        running("b")
        end("b")
        idle()
        assertEquals(1, peak)
        assertEquals(listOf("a", "d", "b"), started.toList())
    }

    @Test fun pausingAndCancellingOneLeavesTheOthersRunning() {
        add(row("a"), row("b"), row("c"))
        start()
        running("a", "b", "c")
        runner.pause("a")
        await("a paused") { state("a") == DownloadState.PAUSED }
        runner.cancel("b")
        await("b gone") { state("b") == null }
        running("c")
        assertEquals(DownloadState.DOWNLOADING, state("c"))
    }

    @Test fun hostStopRequeuesAllBeforeIdleAndKeepsAUserPause() {
        add(row("a"), row("b"), row("c"))
        cleanups["a"] = CompletableDeferred()
        var atIdle = emptyList<DownloadState?>()
        session = runner.start { atIdle = listOf("a", "b", "c").map(::state); causes += it }!!
        running("a", "b", "c")
        runner.pause("a")
        runner.stop(session)
        await("b and c requeued") { state("b") == DownloadState.QUEUED && state("c") == DownloadState.QUEUED }
        assertTrue(causes.isEmpty())
        cleanups.getValue("a").complete(Unit)
        idle()
        assertEquals(listOf(DownloadState.PAUSED, DownloadState.QUEUED, DownloadState.QUEUED), atIdle)
        assertEquals(listOf(DownloadQueueRunner.StopCause.HOST_STOPPED), causes)
    }

    @Test fun aRequeuedRowWaitsForItsOldRunThenStartsAgain() {
        add(row("a"), row("b"))
        cleanups["a"] = CompletableDeferred()
        start()
        running("a", "b")
        runner.pause("a")
        await("a out of the engine") { "a" !in inEngine }
        // Resumed while the old run is still cleaning up.
        runBlocking { dao.updateState("a", DownloadState.QUEUED) }
        add(row("c", at = 10))
        lookedAgain()
        assertEquals(1, started.count { it == "a" })
        cleanups.getValue("a").complete(Unit)
        await("a paused by the old run") { state("a") == DownloadState.PAUSED }
        runBlocking { dao.updateState("a", DownloadState.QUEUED) }
        runner.offerWork()
        running("a", "b", "c")
        assertEquals(2, started.count { it == "a" })
    }

    @Test fun workOfferedWhileRunningFillsASlot() {
        add(row("a"))
        start()
        running("a")
        add(row("b", at = 10))
        assertTrue(runner.offerWork())
        running("a", "b")
    }

    @Test fun workOfferedAtDrainIsNotLost() {
        add(row("a"))
        start()
        running("a")
        add(row("b", at = 10))
        end("a")
        // Either the live session takes it, or the caller is told to start a new one.
        if (!runner.offerWork()) { idle(); start() }
        running("b")
    }

    @Test fun storageFullWaitsForRunningFiles() {
        val half = 600_000_000L
        runBlocking { settings.setStorageLimitGb(1) }
        add(row("a", size = half), row("b", size = half))
        start()
        running("a")
        lookedAgain()
        assertEquals(listOf("a"), started.toList())
        assertTrue(causes.isEmpty())
        end("a")
        idle()
        assertEquals(listOf(DownloadQueueRunner.StopCause.STORAGE_FULL), causes)
        assertEquals(DownloadState.QUEUED, state("b"))
    }

    @Test fun deferredStartsNothingMoreAndWaitsForRunningFiles() {
        add(row("a"), row("b"), row("c"), row("d"))
        start()
        running("a", "b", "c")
        end("a", DownloadOutcome.Deferred("later"))
        await("a requeued") { state("a") == DownloadState.QUEUED }
        end("b")
        running("c")
        assertTrue(causes.isEmpty())
        end("c", DownloadOutcome.Deferred("later"))
        idle()
        assertEquals(listOf(DownloadQueueRunner.StopCause.DEFERRED), causes)
        assertEquals(DownloadState.QUEUED, state("d"))
        assertFalse("d" in started)
    }

    @Test fun aSecondSessionWaitsForTheFirstOnesCleanup() {
        add(row("a"))
        cleanups["a"] = CompletableDeferred()
        start()
        running("a")
        runner.stop(session)
        await("a out of the engine") { "a" !in inEngine }
        val first = session
        start()
        assertFalse(first.loop!!.isCompleted)
        assertEquals(1, started.size)
        cleanups.remove("a")!!.complete(Unit)
        await("a restarted") { started.size == 2 }
        assertTrue(first.loop!!.isCompleted)
    }

    @Test fun cancelDeletesTheFilesOfARunningFile() {
        val part = File.createTempFile("run", ".part")
        add(row("a").copy(partFilePath = part.path, finalFilePath = part.path.removeSuffix(".part")))
        start()
        running("a")
        runner.cancel("a")
        await("row gone") { state("a") == null }
        assertFalse(part.exists())
    }
}
