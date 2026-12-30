package com.abhinavxt.debforge.ui.video

import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.data.playback.AudioLists
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.data.provider.ProviderRegistry
import com.abhinavxt.debforge.data.youtube.YouTubeResolver
import com.abhinavxt.debforge.domain.DefaultQuality
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.domain.YouTubeSearchResult
import com.abhinavxt.debforge.domain.YouTubeVideo
import com.abhinavxt.debforge.download.DownloadController
import com.abhinavxt.debforge.download.DownloadSpace
import com.abhinavxt.debforge.download.youtube.YouTubeEnqueuer
import com.abhinavxt.debforge.player.AudioPlayer
import com.abhinavxt.debforge.player.UpNext
import com.abhinavxt.debforge.player.VideoHandoff
import com.abhinavxt.debforge.player.VideoLauncher
import com.abhinavxt.debforge.player.cast.DlnaCaster
import com.abhinavxt.debforge.ui.browse.PlayRequest
import com.abhinavxt.debforge.ui.browse.YtStream
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.runBlocking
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
import javax.inject.Inject

/** Up next on the watch page: a downloaded video plays from its file; a single stream has a next one. */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class UpNextPlaybackTest {
    @get:Rule val hilt = HiltAndroidRule(this)
    @Inject lateinit var launcher: VideoLauncher
    @Inject lateinit var settings: SettingsStore
    @Inject lateinit var caster: DlnaCaster
    @Inject lateinit var enqueuer: YouTubeEnqueuer
    @Inject lateinit var downloads: DownloadController
    @Inject lateinit var audio: AudioPlayer
    @Inject lateinit var lists: AudioLists
    @Inject lateinit var providers: ProviderRegistry
    @Inject lateinit var space: DownloadSpace
    @Inject lateinit var upNext: UpNext
    @Inject lateinit var handoff: VideoHandoff
    @Inject lateinit var dao: DownloadDao

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val models = androidx.lifecycle.ViewModelStore()
    private val videoId = "vid00000001"
    private lateinit var file: File
    // No network: a stream lookup fails instead of reaching YouTube.
    private val resolver = YouTubeResolver(okhttp3.OkHttpClient.Builder().addInterceptor { throw java.io.IOException("offline") }.build())
    private lateinit var vm: VideoHostViewModel
    private var failed = false

    @Before fun setUp() {
        hilt.inject()
        file = File(android.os.Environment.getExternalStorageDirectory(), "v.mp4").also { it.writeBytes(ByteArray(16)) }
        runBlocking {
            settings.setYouTubeQuality(DefaultQuality.P720)
            dao.upsert(
                DownloadEntity(
                    id = "d1", provider = ProviderId.DIRECT, filename = "v.mp4", sourceRef = YouTubeLinks.sourceRef(videoId, 137, 140),
                    downloadUrl = "", host = "", filesize = 16, chunksAllowed = 1, state = DownloadState.COMPLETED,
                    finalFilePath = file.path, updatedAt = 1,
                )
            )
        }
        vm = VideoHostViewModel(app, launcher, settings, caster, resolver, enqueuer, downloads, audio, lists, providers, space, upNext, handoff)
        models.put("vm", vm)
        launcher.open(app, stream("aaaaaaaaaaa"))
    }

    @After fun tearDown() {
        launcher.close()
        models.clear()
        repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10)); Thread.sleep(10) }
        // FileProvider remembers its roots for the whole process.
        val cache = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (cache.get(null) as MutableMap<*, *>).clear()
    }

    private fun stream(id: String) =
        PlayRequest(Uri.parse("https://example.invalid/$id"), id, youtube = YtStream(YouTubeLinks.sourceRef(id, 134, 140), id, "https://example.invalid/a", 360))

    private fun related(id: String, sec: Long = 60) = YouTubeSearchResult(YouTubeLinks.watchUrl(id), id, "c", sec, null)

    private fun settle(done: () -> Boolean) {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10))
            if (done()) return
            Thread.sleep(10)
        }
    }

    private fun tap(id: String = videoId) {
        vm.playRelated(related(id), loading = {}, failed = { failed = true })
    }

    private val playingUri get() = launcher.active.value?.request?.uri

    @Test fun `a downloaded video plays its file`() {
        tap()
        settle { playingUri?.scheme == "content" || failed }
        assertEquals("content", playingUri?.scheme)
        assertNull(launcher.session.youtube)
        assertFalse(launcher.session.hasNext)
    }

    @Test fun `audio mode plays the download as audio and closes the video`() {
        runBlocking { settings.setYouTubeQuality(DefaultQuality.AUDIO) }
        tap()
        settle { launcher.active.value == null || failed }
        assertNull(launcher.active.value)
        assertFalse(failed)
    }

    @Test fun `a video that is not downloaded is looked up as a stream`() {
        tap("vid00000002") // no network here, so the lookup fails
        settle { failed }
        assertTrue(failed)
        assertEquals("aaaaaaaaaaa", launcher.session.youtube?.videoId)
    }

    @Test fun `a deleted file is not played`() {
        file.delete()
        tap()
        settle { failed }
        assertTrue(failed)
        assertEquals("aaaaaaaaaaa", launcher.session.youtube?.videoId)
    }

    @Test fun `a video closed during the lookup stays closed`() {
        tap()
        launcher.close()
        repeat(100) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10)); Thread.sleep(10) }
        assertNull(launcher.active.value)
    }

    @Test fun `only a copy in the picked quality replaces the stream`() = runBlocking {
        assertNull(handoff.localVideoRequest(videoId, accept = { it.videoItag == 136 }))
        assertEquals("d1", handoff.localVideoRequest(videoId, accept = { it.videoItag == 137 })?.item?.id)
        assertNull(handoff.localAudioTrack(videoId, 251))
        assertEquals("d1", handoff.localAudioTrack(videoId, 140)?.id)
    }

    private fun details(id: String, vararg next: YouTubeSearchResult) = YouTubeVideo(
        id = id, title = id, uploader = "c", durationSec = 60, thumbnailUrl = null, streams = emptyList(),
        subtitles = emptyList(), related = next.toList(),
    )

    @Test fun `a streamed video has its first unplayed related video as next`() {
        val session = launcher.session
        assertFalse(session.hasNext)
        // Itself, a live stream and the one already watched are passed over.
        session.offerRelated(details("aaaaaaaaaaa", related("aaaaaaaaaaa"), related("livelive000", 0), related("bbbbbbbbbbb")))
        assertEquals(listOf("ytstream:bbbbbbbbbbb"), session.upcomingEpisodes.map { it.item.id })
        assertFalse(session.hasPrevious)
        assertFalse(session.goesOnAtEnd) // "Autoplay related videos" is off
        launcher.open(app, stream("bbbbbbbbbbb"), video = details("bbbbbbbbbbb", related("aaaaaaaaaaa")))
        assertFalse("no loop back", session.hasNext)
    }

    @Test fun `details of another video are not taken`() {
        launcher.session.offerRelated(details("zzzzzzzzzzz", related("bbbbbbbbbbb")))
        assertFalse(launcher.session.hasNext)
    }

    @Test fun `a playlist or show queue is never replaced by related videos`() {
        val queue = com.abhinavxt.debforge.player.session.EpisodeQueue()
        val items = com.abhinavxt.debforge.player.session.relatedQueue(listOf(related("bbbbbbbbbbb")), emptySet())
        queue.load(UpNext.Queue(current = items.first(), playlist = true))
        assertFalse(queue.loadRelated(items))
        assertTrue(queue.next.isEmpty())
    }
}
