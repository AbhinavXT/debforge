package com.abhinavxt.debforge.download

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.local.DebForgeDatabase
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.data.youtube.YouTubeResolver
import com.abhinavxt.debforge.domain.Container
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.StreamKind
import com.abhinavxt.debforge.domain.YouTubeStream
import com.abhinavxt.debforge.domain.YouTubeVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Picking the format at the first run, and the queries around it, against a real database. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class YouTubeSettleTest {
    private lateinit var db: DebForgeDatabase
    private lateinit var source: YouTubeSource
    private lateinit var dir: File
    private val dao get() = db.downloadDao()

    private val video = YouTubeVideo(
        "vid00000001", "A", "C", 10, null,
        listOf(
            YouTubeStream(247, "v", StreamKind.VIDEO, Container.WEBM, "vp9", height = 720, contentLength = 7),
            YouTubeStream(251, "a", StreamKind.AUDIO, Container.WEBM, "opus", contentLength = 3),
        ),
    )

    @Before fun open() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        DownloadFiles.init(context)
        db = Room.inMemoryDatabaseBuilder(context, DebForgeDatabase::class.java).allowMainThreadQueries().build()
        source = YouTubeSource(YouTubeResolver(OkHttpClient()), db.chunkDao(), dao, DownloadPaths(dao), YouTubeGate())
        dir = File(context.filesDir, "dl").apply { mkdirs() }
    }

    @After fun close() = db.close()

    private fun row(id: String, ref: String = "yt:vid00000001:-720:0", name: String = "007 - A [720p].mp4",
                    state: DownloadState = DownloadState.DOWNLOADING, createdAt: Long = 1) = DownloadEntity(
        id = id, provider = ProviderId.DIRECT, filename = name, sourceRef = ref, downloadUrl = "", host = "YouTube",
        filesize = 0, chunksAllowed = 1, state = state, createdAt = createdAt,
        finalFilePath = File(dir, name).path, partFilePath = File(dir, name).path + ".part",
    )

    @Test fun settleWritesItagsNamePathsAndSize() = runBlocking {
        val queued = row("yt:vid00000001:-720:0")
        dao.upsert(queued)
        val settled = source.settle(queued, video)
        val stored = dao.getById(queued.id)!!
        assertEquals("yt:vid00000001:247:251", stored.sourceRef)
        assertEquals("007 - A [720p].webm", stored.filename)
        assertEquals(File(dir, stored.filename).path, stored.finalFilePath)
        assertEquals(stored.finalFilePath + ".part", stored.partFilePath)
        assertEquals(10L, stored.filesize)
        assertEquals(stored.finalFilePath, settled.finalFilePath)
        // A second run leaves the settled row alone.
        assertEquals(stored, source.settle(stored, video))
    }

    @Test fun aClashingNameGetsASuffix() = runBlocking {
        File(dir, "007 - A [720p].webm").writeText("x")
        val queued = row("q")
        dao.upsert(queued)
        assertEquals(File(dir, "007 - A [720p] (1).webm").path, source.settle(queued, video).finalFilePath)
    }

    @Test fun aRowNoLongerRunningIsLeftAlone() = runBlocking {
        val paused = row("q", state = DownloadState.PAUSED)
        dao.upsert(paused)
        assertThrows(CancellationException::class.java) { runBlocking { source.settle(paused, video) } }
        assertEquals(paused, dao.getById("q"))
        dao.delete("q")
        assertThrows(CancellationException::class.java) { runBlocking { source.settle(paused, video) } }
        assertEquals(null, dao.getById("q"))
    }

    @Test fun aFormatAlreadyHeldByAnotherRowFailsForGood() = runBlocking {
        dao.upsert(row("other", ref = "yt:vid00000001:247:251", name = "A.webm", state = DownloadState.COMPLETED))
        val queued = row("q")
        dao.upsert(queued)
        val e = assertThrows(PermanentDownloadException::class.java) { runBlocking { source.settle(queued, video) } }
        assertEquals("Already in your downloads", e.message)
        assertEquals(queued, dao.getById("q"))
    }

    @Test fun aFailedRowWithTheSameFormatDoesNotCount() = runBlocking {
        dao.upsert(row("other", ref = "yt:vid00000001:247:251", name = "A.webm", state = DownloadState.FAILED))
        val queued = row("q")
        dao.upsert(queued)
        assertEquals("yt:vid00000001:247:251", source.settle(queued, video).sourceRef)
    }

    @Test fun rowsOfTheSameMillisecondKeepInsertionOrder() = runBlocking {
        // Ids in an order that neither sorting would give back.
        for (id in listOf("c", "a", "b")) dao.upsert(row(id, state = DownloadState.QUEUED))
        dao.upsert(row("plain", ref = "https://x/f.mkv", state = DownloadState.QUEUED))
        val order = mutableListOf<String>()
        repeat(4) {
            val next = dao.nextInState()!!
            order += next.id
            if (it == 0) assertEquals("plain", dao.nextQueuedNotYouTube()!!.id)
            dao.delete(next.id)
        }
        assertEquals(listOf("c", "a", "b", "plain"), order)
    }
}
