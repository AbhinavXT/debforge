package com.abhinavxt.debforge.player.car

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Process
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.player.AudioPlayer
import com.abhinavxt.debforge.player.AudioTrack
import com.abhinavxt.debforge.player.BackgroundPlayback
import com.abhinavxt.debforge.player.BackgroundPlaybackService
import com.abhinavxt.debforge.player.IdlePlayer
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import java.util.concurrent.Future
import javax.inject.Inject

/** The service as a car keeps it: bound, so a stop ends playback but not the service. Robolectric never destroys it by itself. */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class CarSessionTest {
    @get:Rule val hilt = HiltAndroidRule(this)
    @Inject lateinit var downloads: DownloadDao
    @Inject lateinit var audio: AudioPlayer
    @Inject lateinit var carLibrary: CarLibrary
    @Inject lateinit var historyDao: com.abhinavxt.debforge.data.history.HistoryDao

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private lateinit var control: ServiceController<BackgroundPlaybackService>
    private val service get() = control.get()
    private val players = ArrayList<ExoPlayer>()
    private val browserBind = Intent("android.media.browse.MediaBrowserService")

    @Before fun setUp() {
        hilt.inject()
        control = Robolectric.buildService(BackgroundPlaybackService::class.java, Intent(app, BackgroundPlaybackService::class.java))
    }

    @After fun tearDown() {
        audio.clear()
        BackgroundPlayback.player = null
        BackgroundPlayback.openIntent = null
        runCatching { control.destroy() }
        players.forEach { it.release() }
        // A DataStore write left waiting for this test's main looper would block every later test of the process.
        repeat(20) { idle(); Thread.sleep(20) }
    }

    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(300))

    private fun player() = ExoPlayer.Builder(app).build().also { players += it; it.setMediaItem(MediaItem.fromUri("file:///x.mp3")) }

    private fun handOver(p: Player, audio: Boolean) {
        BackgroundPlayback.player = p
        BackgroundPlayback.openIntent = if (audio) Intent(app, com.abhinavxt.debforge.MainActivity::class.java) else null
    }

    private fun library(): MediaLibrarySession = service.sessions.first { it.id == "" } as MediaLibrarySession

    private fun <T> Future<T>.await(): T {
        repeat(60) { if (!isDone) { idle(); Thread.sleep(20) } }
        assertTrue("not done", isDone)
        return get()
    }

    @Test fun bindBeforeAnyAudioThenHandOversAndStops() {
        control.create()
        assertFalse(service.isUp)
        assertFalse(service.hasSession) // a plain creation makes no session
        assertNotNull(service.onBind(browserBind))
        val lib = library()
        assertTrue(lib.player is IdlePlayer)
        assertTrue(service.hasSession)
        repeat(3) { // stop and play again while bound
            val p = player()
            handOver(p, audio = true)
            control.startCommand(0, it)
            assertTrue(service.isUp)
            assertSame(lib, library())
            assertSame(p, lib.player)
            BackgroundPlayback.player = null
            BackgroundPlayback.stop(app)
            assertFalse(service.isUp)
            assertTrue(lib.player is IdlePlayer)
            p.release()
            idle()
        }
        // Media3's own late start finds nothing handed over: no crash, still idle.
        control.startCommand(0, 9)
        assertFalse(service.isUp)
        assertSame(lib, library())
    }

    @Test fun aBindAloneDoesNotTakeAStalePlayer() {
        val p = player()
        handOver(p, audio = true) // left behind by a stop that kept the player
        control.create()
        assertNotNull(service.onBind(browserBind))
        assertFalse(service.isUp)
        assertTrue(library().player is IdlePlayer)
        control.startCommand(0, 1) // a real start attaches it
        assertTrue(service.isUp)
        assertSame(p, library().player)
    }

    @Test fun withoutACarTheSessionIsBuiltAroundThePlayerAndEndsWithTheService() {
        val p = player()
        handOver(p, audio = true)
        control.create().startCommand(0, 1)
        assertSame(p, library().player)
        assertEquals(1, service.sessions.size)
        BackgroundPlayback.stop(app)
        control.destroy()
        assertTrue(service.sessions.isEmpty())
        assertNull(BackgroundPlayback.service)
        assertEquals(1, p.mediaItemCount) // the player is not ours to release
    }

    @Test fun videoHasItsOwnSessionAndACarNeverGetsIt() {
        val v = player()
        handOver(v, audio = false)
        control.create().startCommand(0, 1)
        assertEquals(listOf("background_video"), service.sessions.map { it.id }) // no idle session to steal media keys
        val video = service.sessions.single()
        assertSame(video, service.onGetSession(controllerInfo(Process.myUid())))
        assertNotNull(service.onBind(browserBind))
        assertTrue(library().player is IdlePlayer)
        assertSame(library(), service.onGetSession(controllerInfo(99, trusted = true)))
        // audio takes over
        val a = player()
        handOver(a, audio = true)
        control.startCommand(0, 2)
        assertEquals(listOf(""), service.sessions.map { it.id })
        assertSame(a, library().player)
        assertEquals(1, v.mediaItemCount)
        // and video again
        handOver(v, audio = false)
        control.startCommand(0, 3)
        assertTrue(library().player is IdlePlayer)
        assertEquals(setOf("", "background_video"), service.sessions.map { it.id }.toSet())
        idle()
    }

    @Test fun aDeferredStopLetsGoOfThePlayerAtOnce() {
        val p = player()
        handOver(p, audio = true)
        control.create().startCommand(0, 1)
        BackgroundPlayback.foregroundStart.foregroundStartRequested()
        BackgroundPlayback.player = null
        BackgroundPlayback.stop(app)
        assertTrue(library().player is IdlePlayer)
        val intent = Intent(app, BackgroundPlaybackService::class.java).putExtra(BackgroundPlayback.EXTRA_FOREGROUND_REQUIRED, true)
        service.onStartCommand(intent, 0, 2)
        assertFalse(service.isUp)
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test fun aServiceThatIsOnlyBoundIsStartedAgain() {
        val files = List(2) { i -> File(app.filesDir, "t$i.wav").also { it.writeBytes(silence()) } }
        control.create()
        service.onBind(browserBind)
        while (shadowOf(app).nextStartedService != null) Unit
        audio.play(files.map { AudioTrack(it.name, Uri.fromFile(it), it.name, null, null) }, 0)
        waitFor { audio.state.value.queue.size == 2 }
        assertEquals(BackgroundPlaybackService::class.java.name, shadowOf(app).nextStartedService?.component?.className)
        control.startCommand(0, 1)
        assertTrue(service.isUp)
        // Swiped from recents: the player lives on, the bound service is let go, and Play must start it again.
        service.onTaskRemoved(null)
        assertFalse(service.isUp)
        while (shadowOf(app).nextStartedService != null) Unit
        audio.toggle()
        assertEquals(BackgroundPlaybackService::class.java.name, shadowOf(app).nextStartedService?.component?.className)
        control.startCommand(0, 2)
        assertTrue(service.isUp)
        assertTrue(library().player is ExoPlayer)
    }

    @Test fun playOnTheIdleSessionResumesTheParkedQueue() {
        // Streams of a local server as far as the queue knows, so the restore needs no download rows.
        control.create()
        service.onBind(browserBind)
        audio.play(listOf("t0.wav", "t1.wav").map { AudioTrack(it, Uri.parse("http://127.0.0.1:9/$it"), it, null, null) }, 1)
        waitFor { audio.state.value.queue.size == 2 }
        control.startCommand(0, 1)
        audio.parkForVideo()
        assertFalse(service.isUp)
        waitFor { audio.state.value.queue.isNotEmpty() }
        while (shadowOf(app).nextStartedService != null) Unit
        val controller = MediaBrowser.Builder(app, library().token).buildAsync().await()
        controller.play()
        waitFor { shadowOf(app).nextStartedService?.component?.className == BackgroundPlaybackService::class.java.name }
        control.startCommand(0, 2)
        assertTrue(service.isUp)
        assertTrue(library().player is ExoPlayer)
        controller.release()
        idle()
    }

    @Test fun browsingPagesAndPlayingAnIdGoesThroughAudioPlayer() = runBlocking {
        seedTracks(3)
        control.create()
        service.onBind(browserBind)
        val lib = library()
        val browserFuture = MediaBrowser.Builder(app, lib.token).buildAsync()
        val browser = browserFuture.await()
        assertEquals("root", browser.getLibraryRoot(null).await().value?.mediaId)
        assertEquals(listOf("continue", "music", "playlists", "podcasts"), browser.getChildren("root", 0, 50, null).await().value?.map { it.mediaId })
        assertEquals(3, browser.getChildren("tracks", 0, 50, null).await().value?.size)
        assertEquals(1, browser.getChildren("tracks", 1, 2, null).await().value?.size)
        assertEquals(1, browser.getChildren("groups:ARTISTS", 0, 50, null).await().value?.size)
        assertEquals(1, browser.getChildren("groups:FOLDERS", 0, 50, null).await().value?.size)
        val album = browser.getChildren("groups:ALBUMS", 0, 50, null).await().value!!.single()
        assertEquals(3, browser.getChildren(album.mediaId, 0, 50, null).await().value?.size)
        assertEquals(listOf("favourites", "smart:recent", "smart:never"), browser.getChildren("playlists", 0, 50, null).await().value?.map { it.mediaId })
        assertEquals(0, browser.getChildren("podcasts", 0, 50, null).await().value?.size)
        assertNotSame(0, browser.getChildren("nonsense", 0, 50, null).await().resultCode)
        assertNotSame(0, browser.getChildren("podcast:xx", 0, 50, null).await().resultCode)

        val second = browser.getChildren("tracks", 0, 50, null).await().value!![1]
        browser.setMediaItem(second)
        browser.prepare()
        browser.play()
        waitFor { audio.state.value.queue.size == 3 }
        idle()
        // Started from the session's callback, inside the window a car's command exempts from the background start ban.
        assertEquals(BackgroundPlaybackService::class.java.name, shadowOf(app).nextStartedService?.component?.className)
        assertEquals(parsePlayId(second.mediaId)!!.second, audio.state.value.track?.id)
        assertTrue(lib.player is IdlePlayer) // Media3 wrote nothing; the player arrives with the service start
        control.startCommand(0, 1)
        val exo = lib.player as ExoPlayer
        assertEquals(3, exo.mediaItemCount)
        assertEquals(audio.state.value.track?.id, exo.currentMediaItem?.mediaId)

        // While playing: another id replaces the queue through AudioPlayer; raw items and queue edits do nothing.
        val first = browser.getChildren("tracks", 0, 50, null).await().value!![0]
        browser.setMediaItem(first)
        waitFor { audio.state.value.track?.id == parsePlayId(first.mediaId)!!.second }
        browser.setMediaItem(MediaItem.fromUri(Uri.parse("http://evil/x.mp3")))
        browser.addMediaItem(MediaItem.Builder().setMediaId("evil").setUri("http://evil/x.mp3").build())
        idle()
        assertEquals(3, exo.mediaItemCount)
        assertEquals(audio.state.value.queue.map { it.id }, (0 until 3).map { exo.getMediaItemAt(it).mediaId })
        browser.release()
        idle()
    }

    @Test fun aStopWhileACarIsBoundLeavesNoForegroundOrNotification() {
        startPlayingWhileBound()
        val controller = MediaBrowser.Builder(app, library().token).buildAsync().await()
        controller.stop()
        waitFor { !service.isUp }
        assertTrue(library().player is IdlePlayer)
        assertTrue(shadowOf(service).isForegroundStopped)
        assertNull(shadowOf(app.getSystemService(android.app.NotificationManager::class.java)).getNotification(1001))
        assertTrue(shadowOf(service).isStoppedBySelf) // so the car's unbind ends it
        controller.release()
        idle()
    }

    @Test fun aRefusedForegroundStartPausesAndLetsGo() {
        startPlayingWhileBound()
        assertTrue(library().player.playWhenReady)
        service.onForegroundRefused()
        assertFalse(service.isUp)
        assertTrue(library().player is IdlePlayer)
        assertFalse(audio.state.value.isPlaying)
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    private fun startPlayingWhileBound() {
        val files = List(2) { i -> File(app.filesDir, "s$i.wav").also { it.writeBytes(silence()) } }
        control.create()
        service.onBind(browserBind)
        audio.play(files.map { AudioTrack(it.name, Uri.fromFile(it), it.name, null, null) }, 0)
        waitFor { audio.state.value.queue.size == 2 }
        control.startCommand(0, 1)
        assertTrue(service.isUp)
    }

    @Test fun playlistsOfferOnlyNonEmptySmartLists() = runBlocking {
        assertEquals(listOf("favourites"), carLibrary.children("playlists")!!.map { it.mediaId })
        seedTracks(2)
        assertEquals(listOf("favourites", "smart:recent", "smart:never"), carLibrary.children("playlists")!!.map { it.mediaId })
        historyDao.upsert(com.abhinavxt.debforge.data.history.HistoryEntity(1, "id0", "AUDIO", "LOCAL", null, "s", null, null, "t", null, null, 0, 0, 1, 2))
        assertEquals(listOf("favourites", "smart:most", "smart:recent", "smart:never"), carLibrary.children("playlists")!!.map { it.mediaId })
        assertEquals(1, carLibrary.children("smart:most")!!.size)
        assertEquals(1, carLibrary.children("smart:never")!!.size)
        Unit
    }

    private fun waitFor(done: () -> Boolean) {
        repeat(100) { if (done()) return; idle(); Thread.sleep(20) }
        throw AssertionError("timed out")
    }

    /** A minute of silence: a file that plays, so the player does not drop it as broken. */
    private fun silence(): ByteArray {
        val rate = 8_000
        val data = rate * 60
        return java.nio.ByteBuffer.allocate(44 + data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + data).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(rate).putInt(rate).putShort(1).putShort(8).put("data".toByteArray()).putInt(data).array()
            .also { java.util.Arrays.fill(it, 44, it.size, 128.toByte()) }
    }

    private suspend fun seedTracks(n: Int) = repeat(n) { i ->
        val f = File(android.os.Environment.getExternalStorageDirectory(), "t$i.wav").also { it.writeBytes(silence()) }
        downloads.upsert(DownloadEntity(id = "id$i", provider = ProviderId.TORBOX, filename = f.name, sourceRef = "s", downloadUrl = "", host = "",
            filesize = 64, chunksAllowed = 1, state = DownloadState.COMPLETED, finalFilePath = f.path, artist = "Artist", album = "Album", trackNo = i + 1, updatedAt = i.toLong()))
    }

    private fun controllerInfo(uid: Int, trusted: Boolean = false): MediaSession.ControllerInfo =
        MediaSession.ControllerInfo.createTestOnlyControllerInfo("some.car", 1, uid, 1, 1, trusted, Bundle.EMPTY, false)
}
