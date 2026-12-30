package com.abhinavxt.debforge.download

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.download.DownloadQueueRunner.Step
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.Collections
import javax.inject.Inject

/** Taps and host stops that land in the runner's narrow windows; [DownloadQueueRunner.onStep] holds them open. */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class RunnerRaceTest {
    @get:Rule val hilt = HiltAndroidRule(this)
    @Inject lateinit var runner: DownloadQueueRunner
    @Inject lateinit var dao: DownloadDao

    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val started = Collections.synchronizedList(mutableListOf<String>())
    private val end = CompletableDeferred<DownloadOutcome>()
    /** True: the engine writes COMPLETED and the final file, then is still busy, as in the last steps of a run. */
    @Volatile private var completesEarly = false
    @Volatile private var engineCleanup: CompletableDeferred<Unit>? = null
    @Volatile private var written = false
    private val held = CompletableDeferred<Unit>()
    private val release = CompletableDeferred<Unit>()
    private lateinit var file: File
    private lateinit var session: DownloadQueueRunner.Session

    @Before fun setUp() {
        hilt.inject()
        DownloadFiles.init(app)
        file = File(android.os.Environment.getExternalStorageDirectory().apply { mkdirs() }, "a.mp4").apply { delete() }
        runner.maxFiles = 3
        runner.download = { e ->
            started += e.id
            if (completesEarly) {
                file.writeText("done")
                dao.updateState(e.id, DownloadState.COMPLETED)
                written = true
            }
            try {
                end.await()
            } finally {
                engineCleanup?.let { withContext(NonCancellable) { it.await() } }
            }
        }
        add("a")
    }

    @After fun tearDown() {
        release.complete(Unit)
        engineCleanup?.complete(Unit)
        if (::session.isInitialized) {
            runner.stop(session)
            await { session.loop!!.isCompleted }
        }
        file.delete()
        // FileProvider remembers its roots for the whole process.
        val cache = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (cache.get(null) as MutableMap<*, *>).clear()
    }

    private fun add(id: String, at: Long = 0) = runBlocking {
        dao.upsert(
            DownloadEntity(
                id = id, provider = ProviderId.DIRECT, filename = "$id.mp4", sourceRef = "yt:$id:137:140", downloadUrl = "u",
                host = "h", filesize = 4, chunksAllowed = 1, state = DownloadState.QUEUED, createdAt = at,
                finalFilePath = file.path, partFilePath = file.path + ".part",
            )
        )
    }

    private fun await(done: () -> Boolean) {
        val until = System.currentTimeMillis() + 10_000
        while (!done()) {
            check(System.currentTimeMillis() < until) { "Timed out; started=$started state=${state("a")}" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun state(id: String) = runBlocking { dao.getById(id)?.state }
    private fun holdAt(step: Step) {
        runner.onStep = { at, _ -> if (at == step && !held.isCompleted) { held.complete(Unit); release.await() } }
    }
    private fun start() { session = runner.start {}!! }
    private fun finished() = await { session.loop!!.isCompleted && runner.active.value.isEmpty() }
    private fun running() = await { "a" in started && (!completesEarly || written) }

    // 1: an interrupt during the last steps

    private fun interruptCompleting(interrupt: () -> Unit) {
        completesEarly = true
        start()
        running()
        interrupt()
        finished()
    }

    @Test fun pauseDuringTheLastStepsLeavesItCompleted() {
        interruptCompleting { runner.pause("a") }
        assertEquals(DownloadState.COMPLETED, state("a"))
        val manager = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        assertEquals(1, manager.allNotifications.count { it.extras.getCharSequence("android.text")?.toString() == "a.mp4" })
    }

    @Test fun hostStopDuringTheLastStepsLeavesItCompleted() {
        interruptCompleting { runner.stop(session) }
        assertEquals(DownloadState.COMPLETED, state("a"))
    }

    @Test fun cancelDuringTheLastStepsDeletesTheFinalFile() {
        interruptCompleting { runner.cancel("a") }
        assertEquals(null, state("a"))
        assertFalse(file.exists())
    }

    // 3a: a tap, then a host stop, before the file is claimed

    private fun tapThenStopWhileClaiming(tap: () -> Unit) {
        holdAt(Step.CLAIMING)
        start()
        await { held.isCompleted }
        tap()
        runner.stop(session)
        release.complete(Unit)
        finished()
        assertEquals(emptyList<String>(), started.toList())
    }

    @Test fun pauseBeforeClaimingSurvivesAHostStop() {
        tapThenStopWhileClaiming { runner.pause("a") }
        assertEquals(DownloadState.PAUSED, state("a"))
    }

    @Test fun cancelBeforeClaimingSurvivesAHostStop() {
        tapThenStopWhileClaiming { runner.cancel("a") }
        assertEquals(null, state("a"))
    }

    // 3b: a tap while the finished run is being applied

    private fun tapWhileSettling(outcome: DownloadOutcome, tap: () -> Unit) {
        holdAt(Step.SETTLED)
        start()
        running()
        end.complete(outcome)
        await { held.isCompleted }
        tap()
        release.complete(Unit)
        finished()
    }

    @Test fun latePauseIsApplied() {
        tapWhileSettling(DownloadOutcome.Failure("no")) { runner.pause("a") }
        assertEquals(DownloadState.PAUSED, state("a"))
    }

    @Test fun lateCancelIsApplied() {
        tapWhileSettling(DownloadOutcome.Failure("no")) { runner.cancel("a") }
        assertEquals(null, state("a"))
    }

    @Test fun latePauseLeavesACompletedRowAlone() {
        completesEarly = true
        tapWhileSettling(DownloadOutcome.Success) { runner.pause("a") }
        assertEquals(DownloadState.COMPLETED, state("a"))
    }

    // 3c

    @Test fun pauseAfterCancelStillCancels() {
        engineCleanup = CompletableDeferred()
        start()
        running()
        runner.cancel("a")
        runner.pause("a")
        engineCleanup!!.complete(Unit)
        finished()
        assertEquals(null, state("a"))
    }

    // 4

    @Test fun aRowBeingCancelledIsNotClaimed() {
        holdAt(Step.DELETING)
        runner.cancel("a")
        await { held.isCompleted }
        start()
        finished()
        assertEquals(emptyList<String>(), started.toList())
        release.complete(Unit)
        await { state("a") == null }
    }

    @Test fun aCancelledRowResumedDuringTheDeletesIsStillStopped() {
        holdAt(Step.DELETING)
        runner.cancel("a")
        await { held.isCompleted }
        runBlocking { dao.updateState("a", DownloadState.QUEUED) } // Resume
        start()
        running()
        release.complete(Unit)
        // The engine never ends by itself: only the cancel can free the slot.
        finished()
        assertEquals(null, state("a"))
    }

    @Test fun aCancelDuringTheCompletionStepsKeepsTheFile() {
        completesEarly = true
        tapWhileSettling(DownloadOutcome.Success) { runner.cancel("a") }
        assertEquals(DownloadState.COMPLETED, state("a"))
        assertEquals("done", file.readText())
    }

    @Test fun pauseResumePauseBeforeTheFileIsLetGoStaysPaused() {
        engineCleanup = CompletableDeferred()
        var rounds = 0
        runner.onStep = { at, _ -> if (at == Step.SETTLED && rounds++ == 0) { held.complete(Unit); release.await() } }
        start()
        running()
        runner.pause("a")
        engineCleanup!!.complete(Unit)
        await { held.isCompleted }
        runBlocking { dao.updateState("a", DownloadState.QUEUED) } // Resume
        runner.pause("a")
        release.complete(Unit)
        finished()
        assertEquals(DownloadState.PAUSED, state("a"))
        assertEquals(1, started.size)
    }

    // the guards already there

    @Test fun workOfferedAsTheQueueDrainsIsPickedUpByTheSameSession() {
        var offered = false
        runner.onStep = { at, _ ->
            if (at == Step.DRAINED && !offered) {
                add("b", at = 10)
                offered = runner.offerWork()
            }
        }
        start()
        running()
        end.complete(DownloadOutcome.Failure("no"))
        await { "b" in started }
        assertEquals(true, offered)
    }

    @Test fun aPauseBetweenTheReadAndTheClaimWins() {
        runner.onStep = { at, id -> if (at == Step.CLAIMING) dao.updateState(id, DownloadState.PAUSED) }
        start()
        finished()
        assertEquals(emptyList<String>(), started.toList())
        assertEquals(DownloadState.PAUSED, state("a"))
    }

    // 2

    @Test fun aFolderCreatedByAnotherFileMeanwhileIsFine() {
        val dir = object : File(file.path + "-dir") {
            override fun mkdirs(): Boolean { super.mkdirs(); return false }
        }
        DownloadFiles.ensureDir(dir)
        assertEquals(true, dir.delete())
    }
}
