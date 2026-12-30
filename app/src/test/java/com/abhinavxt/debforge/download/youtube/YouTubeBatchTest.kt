package com.abhinavxt.debforge.download.youtube

import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.data.youtube.YouTubeResolver
import com.abhinavxt.debforge.download.DownloadController
import com.abhinavxt.debforge.download.artworkFile
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertTrue
import com.abhinavxt.debforge.domain.DefaultQuality
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.domain.YouTubeSearchResult
import com.abhinavxt.debforge.domain.youTubeSubtitleId
import com.abhinavxt.debforge.ui.youtube.youTubeDownloadItem
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.inject.Inject

/** A playlist batch queues from the list alone (no lookup: the video ids here do not exist). */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = HiltTestApplication::class)
class YouTubeBatchTest {
    @get:Rule val hilt = HiltAndroidRule(this)

    @Inject lateinit var enqueuer: YouTubeEnqueuer
    @Inject lateinit var settings: SettingsStore
    @Inject lateinit var dao: DownloadDao
    @Inject lateinit var resolver: YouTubeResolver
    @Inject lateinit var downloads: DownloadController

    private val items = (1..104).map {
        val id = "vid%08d".format(it)
        BatchItem(
            YouTubeSearchResult(YouTubeLinks.watchUrl(id), "Part $it", "C", 10, null),
            PlaylistNaming("Mix", it, 3, "Mix"),
        )
    }

    @Before fun setUp() {
        hilt.inject()
        runBlocking { settings.setDownloadDir(android.os.Environment.getExternalStorageDirectory().path) }
    }

    @Test fun cancellingTheCallerStillQueuesEveryVideoInOrder() = runBlocking {
        val work = enqueuer.enqueueAll(items, DefaultQuality.P720, audio = false)
        val screen = launch { work.await() }
        screen.cancelAndJoin()
        assertEquals(BatchResult(104, 0, 0), withTimeout(30_000) { work.await() })
        val rows = dao.observeAll().first()
        assertEquals(104, rows.size)
        val first = dao.nextInState()!!
        assertEquals("001 - Part 1 [720p].mp4", first.filename)
        assertEquals("yt:vid00000001:-720:0", first.sourceRef)
        assertEquals(1, first.trackNo)
        assertEquals(BatchResult(0, 104, 0), enqueuer.enqueueAll(items, DefaultQuality.P720, audio = false).await())
    }

    @Test fun cancellingTheBatchStillFetchesThumbnailsForTheRowsAdded() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("jpg".toResponseBody()).build()
        }.build()
        val app = ApplicationProvider.getApplicationContext<Context>()
        val offline = YouTubeEnqueuer(app, resolver, downloads, dao, settings, http, CoroutineScope(SupervisorJob() + Dispatchers.Default))
        val work = CompletableDeferred<Deferred<BatchResult>>()
        val withThumbs = items.map { it.copy(video = it.video.copy(thumbnailUrl = "https://img.test/t.jpg")) }
        work.complete(offline.enqueueAll(withThumbs, DefaultQuality.P720, audio = false) { i, _ ->
            if (i == 3) runBlocking { work.await() }.cancel()
        })
        work.await().join()
        assertTrue(work.await().isCancelled)
        val ids = dao.allIds()
        assertTrue(ids.size in 2..3)
        withTimeout(10_000) { while (!ids.all { artworkFile(app, it).exists() }) delay(10) }
    }

    @Test fun aSecondBatchQueuesAfterTheFirst() = runBlocking {
        val first = enqueuer.enqueueAll(items.take(20), DefaultQuality.P720, audio = false)
        val second = enqueuer.enqueueAll(items.drop(20).take(20), DefaultQuality.P720, audio = false)
        withTimeout(30_000) { first.await(); second.await() }
        val order = mutableListOf<Int>()
        repeat(40) {
            val next = dao.nextInState()!!
            order += next.trackNo!!
            dao.delete(next.id)
        }
        assertEquals((1..40).toList(), order)
    }

    @Test fun aSettledRowCountsAsAlreadyQueuedForTheSameFormat() = runBlocking {
        enqueuer.enqueueAll(items.take(1), DefaultQuality.P720, audio = false).await()
        val row = dao.nextInState()!!
        dao.upsert(row.copy(sourceRef = "yt:vid00000001:136:140"))
        val exact = youTubeDownloadItem("vid00000001", "Part 1", null, 136, 140, "mp4", 720, 10, null)
        assertEquals(EnqueueResult.ALREADY_QUEUED, enqueuer.tryEnqueue(exact, null))
        // Another row's subtitle is not caught by the ref check.
        val sub = exact.copy(id = youTubeSubtitleId(exact.id, "en"), sourceRef = "https://x/en.vtt", filename = "a.en.vtt")
        assertEquals(EnqueueResult.QUEUED, enqueuer.tryEnqueue(sub, null))
    }
}
