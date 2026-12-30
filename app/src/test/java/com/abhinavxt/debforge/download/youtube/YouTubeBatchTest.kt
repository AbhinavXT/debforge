package com.abhinavxt.debforge.download.youtube

import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.prefs.SettingsStore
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
