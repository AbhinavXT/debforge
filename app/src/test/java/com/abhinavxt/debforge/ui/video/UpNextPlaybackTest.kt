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
import com.abhinavxt.debforge.domain.FormatChoice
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
    @Inject lateinit var positions: com.abhinavxt.debforge.data.playback.PlaybackPositions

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
        launcher.session.lookUpRelated = { throw java.io.IOException("offline") }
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
        assertNull(handoff.localAudioTrack(videoId) { it.audioItag == 251 })
        assertEquals("d1", handoff.localAudioTrack(videoId) { it.audioItag == 140 }?.id)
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
        assertFalse(session.skipMayAdvance) // "Autoplay related videos" is off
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

    // --- Next, the end of a video, and going on through a download ---

    private val session get() = launcher.session
    private val first = "ytstream:aaaaaaaaaaa"

    /** The open stream with the downloaded video as its related one (so Next needs no network); settings loaded. */
    private fun withDownloadNext() {
        repeat(100) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10)); Thread.sleep(2) }
        session.offerRelated(details("aaaaaaaaaaa", related(videoId)))
        assertTrue(session.hasNext)
    }

    private fun end() {
        session.episodes.ended()
        repeat(100) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10)); Thread.sleep(2) }
    }

    @Test fun `Next plays the related video`() {
        withDownloadNext()
        session.playNext()
        settle { session.identity?.itemId == "d1" }
        assertEquals("d1", session.identity?.itemId)
    }

    @Test fun `the end of a video goes on with autoplay on`() {
        withDownloadNext()
        session.episodes.autoplayRelated = true
        assertTrue(session.skipMayAdvance)
        end()
        assertEquals("d1", session.identity?.itemId)
    }

    @Test fun `the end of a video stays with autoplay off`() {
        withDownloadNext()
        session.episodes.autoplayRelated = false
        assertFalse(session.skipMayAdvance)
        end()
        assertEquals(first, session.identity?.itemId)
    }

    @Test fun `Cancel stops both the end and a skip to the end`() {
        withDownloadNext()
        session.episodes.autoplayRelated = true
        session.cancelNext()
        assertFalse(session.skipMayAdvance)
        end()
        assertEquals(first, session.identity?.itemId)
    }

    @Test fun `the sleep timer stops a skip to the end`() {
        withDownloadNext()
        session.episodes.autoplayRelated = true
        session.controls.sleepAtEnd = true
        assertFalse(session.skipMayAdvance)
    }

    private fun queued(id: String) = com.abhinavxt.debforge.player.session.relatedQueue(listOf(related(id)), emptySet()).first()

    @Test fun `a tapped playlist video follows the same rule when skipped to the end`() {
        val key = "ytstream:ccccccccccc"
        upNext.set(key, UpNext.Queue(queued("ccccccccccc"), next = listOf(queued(videoId)), playlist = true, followsAutoplay = true))
        launcher.open(app, stream("ccccccccccc"))
        session.episodes.autoplay = false
        assertFalse(session.skipMayAdvance)
        session.episodes.autoplay = true
        assertTrue(session.skipMayAdvance)
        session.cancelNext()
        assertFalse(session.skipMayAdvance)
    }

    /** As if the player had been at 400 s of 1000 s. */
    private fun atFourTenths(request: PlayRequest) {
        session.open(com.abhinavxt.debforge.player.session.VideoTarget.from(request), resumeAtMs = 400_000)
        com.abhinavxt.debforge.player.session.VideoSession::class.java.getDeclaredField("releasedDurationMs")
            .apply { isAccessible = true }.setLong(session, 1_000_000)
    }

    private fun saved(id: String) = runBlocking { positions.get(id) }

    @Test fun `Next on a single video keeps its resume point`() {
        atFourTenths(stream("aaaaaaaaaaa"))
        withDownloadNext()
        session.playNext()
        settle { session.identity?.itemId == "d1" }
        settle { saved(first) != null }
        assertEquals(400_000L, saved(first)?.positionMs)
        assertFalse(saved(first)!!.finished)
    }

    @Test fun `Next on an episode still marks it watched`() {
        val e1 = runBlocking { handoff.localVideoRequest(videoId)!! }
        val item = e1.item!!
        val e2 = com.abhinavxt.debforge.player.QueuedEpisode(item.copy(id = "e2", downloadUrl = e1.uri.toString()), "E2", null, emptyList())
        upNext.set(item.id, UpNext.Queue(next = listOf(e2)))
        atFourTenths(e1)
        session.playNext()
        settle { session.identity?.itemId == "e2" }
        settle { saved("d1") != null }
        assertTrue(saved("d1")!!.finished)
    }

    // --- a downloaded video's related videos ---

    private fun openDownload() = launcher.open(app, runBlocking { handoff.localVideoRequest(videoId)!! })

    @Test fun `a downloaded video lists its related videos and goes on to them`() {
        session.lookUpRelated = { details(it, related("bbbbbbbbbbb")) }
        openDownload()
        settle { session.hasNext }
        assertEquals(listOf("ytstream:bbbbbbbbbbb"), session.upcomingEpisodes.map { it.item.id })
        val page = WatchDetails(video = session.relatedToDownload)
        val state = VideoUiState(VideoKind.DOWNLOAD, "t", episodes = upcomingRows(session.listedEpisodes))
        assertEquals(WatchListKind.RELATED, listKindFor(state, page)) // not "Next episodes"
    }

    @Test fun `offline a downloaded video just plays`() {
        openDownload()
        settle { false }
        assertNull(session.relatedToDownload)
        assertFalse(session.hasNext)
        assertEquals("d1", session.identity?.itemId)
    }

    @Test fun `a late next starts only while the video still waits at its end`() {
        val ended = androidx.media3.common.Player.STATE_ENDED
        assertTrue(com.abhinavxt.debforge.player.session.waitsAtEnd(ended, playWhenReady = true))
        assertFalse(com.abhinavxt.debforge.player.session.waitsAtEnd(ended, playWhenReady = false)) // sleep timer, headphones out
        assertFalse(com.abhinavxt.debforge.player.session.waitsAtEnd(androidx.media3.common.Player.STATE_READY, playWhenReady = true)) // sought back
        assertFalse(com.abhinavxt.debforge.player.session.waitsAtEnd(null, playWhenReady = false)) // player released
    }

    @Test fun `a late related list does not start a video while the player is released`() {
        val list = kotlinx.coroutines.CompletableDeferred<YouTubeVideo>()
        runBlocking { dao.upsert(dao.getById("d1")!!.copy(id = "d2", sourceRef = YouTubeLinks.sourceRef("ddddddddddd", 137, 140))) }
        session.lookUpRelated = { list.await() }
        launcher.open(app, runBlocking { handoff.localVideoRequest("ddddddddddd")!! })
        repeat(100) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10)); Thread.sleep(2) }
        session.episodes.autoplayRelated = true
        end()
        session.lookUpRelated = { throw java.io.IOException("offline") }
        list.complete(details("ddddddddddd", related(videoId)))
        settle { session.hasNext }
        assertTrue(session.hasNext) // offered, not started
        repeat(100) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10)); Thread.sleep(2) }
        assertEquals("d2", session.identity?.itemId)
    }

    // --- the quality sheet, and a tap the queue has overtaken ---

    private val at137 = FormatChoice(137, 140, "mp4", 0, false, 1080, 30, com.abhinavxt.debforge.domain.Container.entries.first(), 0)
    private val at136 = FormatChoice(136, 140, "mp4", 0, false, 720, 30, com.abhinavxt.debforge.domain.Container.entries.first(), 0)

    private fun ask(pick: FormatChoice?) {
        vm.openAsk(details(videoId), listOf(at137, at136), at136, session.token)
        pick?.let(vm::askSelect)
        vm.askPlay()
        repeat(100) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10)); Thread.sleep(2) }
    }

    @Test fun `Play in the sheet takes the download when the quality was not changed`() {
        ask(null)
        assertEquals("content", playingUri?.scheme)
    }

    @Test fun `Play in the sheet takes the download of the picked quality`() {
        ask(at137)
        assertEquals("content", playingUri?.scheme)
    }

    @Test fun `Play in the sheet does not replace another picked quality with the download`() {
        ask(at136)
        assertEquals("https", playingUri?.scheme)
    }

    @Test fun `a slow tap does not override a later Next`() {
        session.offerRelated(details("aaaaaaaaaaa", related("bbbbbbbbbbb")))
        tap()
        session.playNext()
        settle { false }
        assertEquals("aaaaaaaaaaa", session.youtube?.videoId)
    }

    @Test fun `picture-in-picture trades Forward for Next only for youtube and playlists`() {
        assertEquals(false to true, pipSkips(hasNext = true, nextTakesForward = true, room = 3))
        assertEquals(true to false, pipSkips(hasNext = true, nextTakesForward = false, room = 3))
        assertEquals(true to true, pipSkips(hasNext = true, nextTakesForward = false, room = 5))
        assertEquals(true to false, pipSkips(hasNext = false, nextTakesForward = true, room = 3))
    }
}
