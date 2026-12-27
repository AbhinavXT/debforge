package com.abhinavxt.debforge.player

import android.net.Uri
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.history.HistoryDao
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.data.playback.AudioQueueStore
import com.abhinavxt.debforge.data.playback.AudioResume
import com.abhinavxt.debforge.data.playback.QueueSnapshot
import com.abhinavxt.debforge.data.playback.SavedPosition
import com.abhinavxt.debforge.data.playback.SavedTrack
import com.abhinavxt.debforge.data.playback.Snapshot
import com.abhinavxt.debforge.data.playback.PlaybackDao
import com.abhinavxt.debforge.data.prefs.TokenCipher
import com.abhinavxt.debforge.data.profile.ActiveProfile
import com.abhinavxt.debforge.data.profile.ProfileDao
import com.abhinavxt.debforge.data.profile.ProfileEntity
import com.abhinavxt.debforge.data.subtitles.OpenSubtitlesApi
import com.abhinavxt.debforge.data.subtitles.OpenSubtitlesStore
import com.abhinavxt.debforge.data.trakt.TraktApi
import com.abhinavxt.debforge.data.trakt.TraktStore
import com.abhinavxt.debforge.data.trakt.TraktToken
import com.abhinavxt.debforge.di.ConnectionsModule
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.player.car.CarLibrary
import com.abhinavxt.debforge.player.session.VideoIdentity
import com.abhinavxt.debforge.player.session.VideoSession
import com.abhinavxt.debforge.player.session.VideoTarget
import com.squareup.moshi.Moshi
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.android.testing.UninstallModules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject

/** Playback belongs to the profile it started under, up to and through the stop before a switch. */
@HiltAndroidTest
@UninstallModules(ConnectionsModule::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class PlaybackProfileGuardTest {
    @get:Rule val hilt = HiltAndroidRule(this)

    private val sent = CopyOnWriteArrayList<Request>()
    /** When set, Trakt answers a scrobble stop only once it is counted down. */
    @Volatile private var holdStop: java.util.concurrent.CountDownLatch? = null
    private val server = Interceptor { chain ->
        val request = chain.request()
        sent += request
        if (request.url.encodedPath == "/scrobble/stop") holdStop?.await(10, java.util.concurrent.TimeUnit.SECONDS)
        val body = if (request.url.encodedPath.startsWith("/search/")) """[{"type":"show","show":{"title":"Show","ids":{"trakt":5}}}]""" else "{}"
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("x")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    @BindValue @JvmField
    val traktApi: TraktApi = ConnectionsModule.provideTraktApi(
        OkHttpClient.Builder().addInterceptor(server).build(), Moshi.Builder().build(), TraktStore(app, activeStub())
    )

    @BindValue @JvmField
    val subtitlesApi: OpenSubtitlesApi = ConnectionsModule.provideOpenSubtitlesApi(OkHttpClient(), Moshi.Builder().build(), OpenSubtitlesStore(app))

    @Inject lateinit var guard: PlaybackProfileGuard
    @Inject lateinit var video: VideoSession
    @Inject lateinit var audio: AudioPlayer
    @Inject lateinit var active: ActiveProfile
    @Inject lateinit var profiles: ProfileDao
    @Inject lateinit var positions: PlaybackDao
    @Inject lateinit var history: HistoryDao
    @Inject lateinit var resume: AudioResume
    @Inject lateinit var traktStore: TraktStore
    @Inject lateinit var carLibrary: CarLibrary
    @Inject lateinit var queue: AudioQueueStore
    @Inject lateinit var downloads: DownloadDao
    @Inject lateinit var repository: com.abhinavxt.debforge.data.profile.ProfileRepository

    /** The interceptor only reads tokens, which are stored by profile id, not by who is active. */
    private fun activeStub(): ActiveProfile {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(app, com.abhinavxt.debforge.data.local.DebForgeDatabase::class.java)
            .allowMainThreadQueries().build()
        return ActiveProfile(app, db.profileDao())
    }

    @Before fun setUp() {
        TokenCipher.testKey = SecretKeySpec(ByteArray(32) { 1 }, "AES")
        hilt.inject()
        runBlocking { profiles.insert(ProfileEntity(name = "kid", color = 1, locked = false, position = 1, createdAt = 1)) }
    }

    @After fun tearDown() {
        video.close()
        audio.clear()
        BackgroundPlayback.player = null
        BackgroundPlayback.openIntent = null
        TokenCipher.testKey = null
        repeat(20) { idle(); Thread.sleep(20) }
        // FileProvider remembers its roots for the whole process, and every test here has its own storage.
        val cache = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (cache.get(null) as MutableMap<*, *>).clear()
    }

    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(300))

    private fun waitFor(done: () -> Boolean) {
        repeat(200) { if (done()) return; idle(); Thread.sleep(20) }
        throw AssertionError("timed out")
    }

    /** Runs a suspending call that needs the main looper, pumping it until the call returns. */
    private fun onMain(block: suspend () -> Unit) {
        val job = CoroutineScope(Dispatchers.Main.immediate).launch { block() }
        waitFor { job.isCompleted }
        assertFalse(job.isCancelled)
    }

    /** Silence, 8 kHz 8 bit mono: a file that really plays. Longer than 20 minutes is remembered. */
    private fun wav(name: String, seconds: Int): Uri {
        val data = ByteArray(8000 * seconds) { 128.toByte() }
        val head = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        head.put("RIFF".toByteArray()).putInt(36 + data.size).put("WAVEfmt ".toByteArray())
        head.putInt(16).putShort(1).putShort(1).putInt(8000).putInt(8000).putShort(1).putShort(8)
        head.put("data".toByteArray()).putInt(data.size)
        return Uri.fromFile(File(android.os.Environment.getExternalStorageDirectory(), name).also { it.writeBytes(head.array() + data) })
    }

    /** A finished download of [uri]: what a restored queue needs to find a local track again. */
    private fun downloaded(id: String, uri: Uri) = runBlocking {
        downloads.upsert(
            DownloadEntity(
                id = id, provider = ProviderId.TORBOX, filename = "$id.wav", sourceRef = "s", downloadUrl = "", host = "",
                filesize = 64, chunksAllowed = 1, state = DownloadState.COMPLETED, finalFilePath = uri.path, updatedAt = 1
            )
        )
    }

    private fun scrobbles() = sent.filter { it.url.encodedPath.startsWith("/scrobble/") }
        .map { it.url.pathSegments.last() to it.header("Authorization") }

    private fun startVideo() {
        val target = VideoTarget(
            wav("v.wav", 100), "Show", VideoIdentity("v1", ProviderId.TORBOX, "ref", "Show.S01E02.1080p.mkv", null)
        )
        val token = video.open(target)
        video.hostStarted(token)
        waitFor { (video.player?.duration ?: 0) > 0 }
    }

    @Test fun aSwitchSavesAndScrobblesForTheProfileThatWasPlaying() {
        runBlocking {
            traktStore.setCredentials("client")
            for (p in listOf(1L, 2L)) traktStore.setToken(
                p, TraktToken(accessToken = "token$p", refreshToken = "r$p", expiresIn = 100_000, createdAt = System.currentTimeMillis() / 1000)
            )
        }
        startVideo()
        waitFor { scrobbles().isNotEmpty() }
        active.set(2)
        video.player!!.seekTo(20_000)
        idle()

        onMain { guard.stopForProfileSwitch() }

        // Read at once: all of it is done by the time the call returns.
        assertEquals("stop" to "Bearer token1", scrobbles().last())
        assertTrue(scrobbles().all { it.second == "Bearer token1" })
        runBlocking {
            assertTrue(positions.get(1, "v1")!!.positionMs >= 20_000)
            assertTrue(history.get(1, "v1")!!.positionMs >= 20_000)
            assertNull(positions.get(2, "v1"))
            assertNull(history.get(2, "v1"))
        }
        assertFalse(video.isOpen)
        assertNull(video.player)
    }

    @Test fun audioKeepsWritingToTheProfileItStartedUnder() {
        val minutes = 21 * 60
        val uri = wav("talk.wav", minutes)
        runBlocking {
            resume.save(1, "talk", 100_000, minutes * 1000L)
            resume.save(2, "talk", 200_000, minutes * 1000L)
        }
        downloaded("talk", uri)
        onMain { audio.play(listOf(AudioTrack("talk", uri, "Talk", null, null)), 0) }
        waitFor { audio.state.value.durationMs > 0 }
        assertTrue("resumed at profile 1's spot", audio.positionNow() in 100_000 until 200_000)

        active.set(2)
        audio.seekTo(300_000)
        idle()
        onMain { guard.stopForProfileSwitch() }

        runBlocking {
            assertTrue(resume.get(1, "talk")!!.positionMs >= 300_000)
            assertEquals(200_000, resume.get(2, "talk")!!.positionMs)
            assertTrue(history.get(1, "talk")!!.positionMs >= 300_000)
            assertNull(history.get(2, "talk"))
        }
        assertTrue(audio.state.value.queue.isEmpty())
        // The queue is shared: the next profile is offered it, at its own spot.
        onMain { assertTrue(audio.restore()) }
        assertEquals(listOf("talk"), audio.state.value.queue.map { it.id })
        assertEquals(200_000, audio.positionNow())
    }

    /** Profile 1 plays a long talk, then the app switches to profile 2, which left it at 200 s. */
    private fun talkThenSwitch(): AudioTrack {
        val minutes = 21 * 60
        val talk = AudioTrack("talk2", wav("talk2.wav", minutes), "Talk", null, null)
        runBlocking {
            resume.save(1, talk.id, 100_000, minutes * 1000L)
            resume.save(2, talk.id, 200_000, minutes * 1000L)
        }
        downloaded(talk.id, talk.uri)
        onMain { audio.play(listOf(talk), 0) }
        waitFor { audio.state.value.durationMs > 0 }
        onMain { guard.stopForProfileSwitch() }
        active.set(2)
        return talk
    }

    private fun assertPlaysForProfile2(talk: AudioTrack) {
        waitFor { audio.state.value.durationMs > 0 }
        assertTrue("resumed at profile 2's spot", audio.positionNow() >= 200_000)
        audio.seekTo(300_000)
        idle()
        onMain { guard.stopForProfileSwitch() }
        runBlocking {
            assertTrue(resume.get(2, talk.id)!!.positionMs >= 300_000)
            assertTrue(resume.get(1, talk.id)!!.positionMs in 100_000 until 200_000)
            assertTrue(history.get(2, talk.id)!!.positionMs >= 300_000)
        }
    }

    @Test fun aPlaylistStartedAfterASwitchBelongsToTheNewProfile() {
        val talk = talkThenSwitch()
        onMain { audio.playMixed(listOf(MixedEntry.Local(talk)), 0) }
        assertPlaysForProfile2(talk)
    }

    @Test fun aNewSessionAfterASwitchBelongsToTheNewProfile() {
        val talk = talkThenSwitch()
        onMain { audio.play(listOf(talk), 0) }
        assertPlaysForProfile2(talk)
    }

    @Test fun aSavedQueueNotYetRestoredIsKeptWithoutTheOldSecond() {
        runBlocking {
            queue.saveQueue(
                Snapshot(
                    QueueSnapshot(listOf(SavedTrack("s", "S", null, false, null, null, "http://127.0.0.1:9/s", null)), false, AudioRepeat.OFF, 1f),
                    SavedPosition("s", 50_000, 100_000)
                )
            )
        }
        onMain { guard.stopForProfileSwitch() }
        val kept = runBlocking { queue.load() }!!
        assertEquals(1, kept.queue.tracks.size)
        assertEquals(0, kept.position.positionMs)
    }

    @Test fun aSwitchWhileAVideoPlaysAlsoStopsTheParkedQueue() {
        val song = wav("song.wav", 60)
        downloaded("song", song)
        onMain { audio.play(listOf(AudioTrack("song", song, "Song", null, null)), 0) }
        waitFor { audio.state.value.durationMs > 0 }
        startVideo() // parks the audio
        active.set(2)
        onMain { guard.stopForProfileSwitch() }
        repeat(10) { idle(); Thread.sleep(20) }
        assertTrue(audio.state.value.queue.isEmpty())
        onMain { assertTrue(audio.restore()) }
        assertEquals(listOf("song"), audio.state.value.queue.map { it.id })
        assertEquals(0, audio.positionNow())
    }

    @Test fun aCarIsToldToReadTheProfileListsAgain() {
        val control = Robolectric.buildService(BackgroundPlaybackService::class.java)
        control.create()
        control.get().onBind(android.content.Intent("android.media.browse.MediaBrowserService"))
        val lib = control.get().sessions.single() as MediaLibrarySession
        val changed = CopyOnWriteArrayList<String>()
        val future = MediaBrowser.Builder(app, lib.token).setListener(object : MediaBrowser.Listener {
            override fun onChildrenChanged(browser: MediaBrowser, parentId: String, itemCount: Int, params: LibraryParams?) {
                changed += parentId
            }
        }).buildAsync()
        waitFor { future.isDone }
        val browser = future.get()
        val subscribed = listOf("root", "continue").map { browser.subscribe(it, null) }
        waitFor { subscribed.all { it.isDone } }
        idle()
        changed.clear()

        onMain { carLibrary.onProfileChanged() }

        waitFor { changed.containsAll(listOf("root", "continue")) }
        browser.release()
        idle()
        control.destroy()
    }

    @Test fun playbackStartedWhileTheSwitchIsStillStoppingDoesNotOutliveIt() {
        runBlocking {
            traktStore.setCredentials("client")
            traktStore.setToken(1, TraktToken(accessToken = "token1", refreshToken = "r1", expiresIn = 100_000, createdAt = System.currentTimeMillis() / 1000))
        }
        startVideo()
        waitFor { scrobbles().isNotEmpty() }
        val release = java.util.concurrent.CountDownLatch(1)
        holdStop = release
        val job = CoroutineScope(Dispatchers.Main.immediate).launch { guard.stopForProfileSwitch() }
        waitFor { scrobbles().last().first == "stop" }
        assertFalse(job.isCompleted)

        val song = wav("late.wav", 60)
        audio.play(listOf(AudioTrack("late", song, "Late", null, null)), 0)
        waitFor { audio.state.value.queue.isNotEmpty() }
        release.countDown()
        waitFor { job.isCompleted }

        assertFalse(audio.isActive)
        assertFalse(video.isOpen)
    }

    @Test fun aQueueStartedWhileLockedIsRecordedOnceTheProfileIsPassed() {
        runBlocking { profiles.setLock(2, true, "h", "s") }
        active.set(2)
        val song = wav("guest.wav", 60)
        onMain { audio.play(listOf(AudioTrack("guest", song, "Guest", null, null)), 0) }
        waitFor { audio.state.value.durationMs > 0 }
        audio.seekTo(20_000)
        audio.toggle() // pause: would record, were the profile passed
        idle()
        runBlocking { assertNull(history.get(2, "guest")) }

        repository.unlocked(2)

        waitFor { runBlocking { history.get(2, "guest") } != null }
        runBlocking { assertTrue(history.get(2, "guest")!!.positionMs >= 20_000) }
    }

    @Test fun aProfilePassedWhileTheQueueWasLookedUpOwnsIt() {
        runBlocking { profiles.setLock(2, true, "h", "s") }
        active.set(2)
        audio.state // the player and its watch on the locks exist before the pass
        repository.unlocked(2)
        repeat(10) { idle(); Thread.sleep(20) }

        // What a start gets when its owner was read before the pass: nobody (-1).
        val start = AudioPlayer::class.java.getDeclaredMethod(
            "start", List::class.java, Int::class.javaPrimitiveType, Long::class.javaPrimitiveType, Long::class.javaPrimitiveType
        ).apply { isAccessible = true }
        start.invoke(audio, listOf(AudioTrack("raced", wav("raced.wav", 60), "Raced", null, null)), 0, 0L, -1L)
        waitFor { audio.state.value.run { isPlaying && durationMs > 0 } }
        audio.seekTo(20_000)
        // Still playing: the history is written every few seconds, but never for nobody.
        waitFor { runBlocking { history.get(2, "raced") } != null }
    }
}
