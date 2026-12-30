package com.abhinavxt.debforge.download

import android.app.NotificationManager
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.domain.Container
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.StreamKind
import com.abhinavxt.debforge.domain.YouTubeStream
import com.abhinavxt.debforge.domain.YouTubeVideo
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import javax.inject.Inject

/** A row that picks its format while the runner runs it: the new name and paths are what every later step uses. */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class SettledRunnerTest {
    @get:Rule val hilt = HiltAndroidRule(this)
    @Inject lateinit var runner: DownloadQueueRunner
    @Inject lateinit var dao: DownloadDao
    @Inject lateinit var source: YouTubeSource

    private val app = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var dir: File
    private lateinit var other: File
    private lateinit var session: DownloadQueueRunner.Session
    @Volatile private var end = CompletableDeferred<Unit>()
    @Volatile private var runs = 0

    private val video = YouTubeVideo(
        "vid00000001", "A", "C", 10, null,
        listOf(
            YouTubeStream(247, "v", StreamKind.VIDEO, Container.WEBM, "vp9", height = 720, contentLength = 7),
            YouTubeStream(251, "a", StreamKind.AUDIO, Container.WEBM, "opus", contentLength = 3),
        ),
    )

    private val settledPart get() = File(dir, "A [720p] (1).webm.part")
    private val settledFinal get() = File(dir, "A [720p] (1).webm")

    @Before fun setUp() {
        hilt.inject()
        DownloadFiles.init(app)
        dir = File(android.os.Environment.getExternalStorageDirectory(), "settled").apply { mkdirs() }
        // Someone else's file under the name this video would otherwise take.
        other = File(dir, "A [720p].webm").apply { writeText("other") }
        runner.download = { e ->
            val row = source.settle(dao.getById(e.id)!!, video)
            File(row.partFilePath!!).writeText("video")
            File(row.partFilePath + ".audio").writeText("audio")
            runs++
            end.await()
            File(row.partFilePath!!).renameTo(File(row.finalFilePath!!))
            File(row.partFilePath + ".audio").delete()
            dao.updateState(row.id, DownloadState.COMPLETED)
            DownloadOutcome.Success
        }
        runBlocking {
            dao.upsert(
                DownloadEntity(
                    id = ID, provider = ProviderId.DIRECT, filename = "A [720p].mp4", sourceRef = ID, downloadUrl = "",
                    host = "YouTube", filesize = 0, chunksAllowed = 1, state = DownloadState.QUEUED,
                    finalFilePath = File(dir, "A [720p].mp4").path, partFilePath = File(dir, "A [720p].mp4.part").path,
                )
            )
        }
        session = runner.start {}!!
        await { runs == 1 }
    }

    @After fun tearDown() {
        runner.stop(session)
        await { session.loop!!.isCompleted }
        dir.deleteRecursively()
        // FileProvider remembers its roots for the whole process.
        val cache = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (cache.get(null) as MutableMap<*, *>).clear()
    }

    private fun await(done: () -> Boolean) {
        val until = System.currentTimeMillis() + 10_000
        while (!done()) {
            check(System.currentTimeMillis() < until) { "Timed out; runs=$runs files=${dir.list()?.toList()}" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun stored() = runBlocking { dao.getById(ID) }

    @Test fun cancelWhileRunningRemovesOnlyItsOwnFiles() {
        assertEquals(settledFinal.path, stored()!!.finalFilePath)
        runner.cancel(ID)
        await { stored() == null && runner.active.value.isEmpty() }
        assertEquals(listOf(other.name), dir.list()!!.toList())
        assertEquals("other", other.readText())
    }

    @Test fun pauseThenResumeKeepsTheSettledRowAndItsFiles() {
        val before = stored()!!
        runner.pause(ID)
        await { stored()!!.state == DownloadState.PAUSED && runner.active.value.isEmpty() && session.loop!!.isCompleted }
        assertTrue(settledPart.exists())
        runBlocking { dao.updateState(ID, DownloadState.QUEUED) }
        session = runner.start {}!!
        await { runs == 2 }
        val after = stored()!!
        assertEquals(before.filename, after.filename)
        assertEquals(before.partFilePath, after.partFilePath)
        assertEquals(before.sourceRef, after.sourceRef)
        assertFalse(File(dir, "A [720p] (2).webm.part").exists())
        assertTrue(other.exists())
    }

    @Test fun completionUsesTheSettledNameAndPath() {
        end.complete(Unit)
        val notices = shadowOf(app.getSystemService(NotificationManager::class.java))
        await { notices.allNotifications.any { it.extras.getCharSequence("android.text")?.toString() == "A [720p].webm" } }
        assertEquals(DownloadState.COMPLETED, stored()!!.state)
        assertEquals(setOf(other.name, settledFinal.name), dir.list()!!.toSet())
    }

    private companion object {
        const val ID = "yt:vid00000001:-720:0"
    }
}
