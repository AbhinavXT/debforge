package com.abhinavxt.debforge.player.car

import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.data.history.PlayHistory
import com.abhinavxt.debforge.data.playback.AudioResume
import com.abhinavxt.debforge.data.playback.AudioQueueStore
import com.abhinavxt.debforge.data.playback.QueueSnapshot
import com.abhinavxt.debforge.data.playback.SavedPosition
import com.abhinavxt.debforge.data.playback.SavedTrack
import com.abhinavxt.debforge.data.playback.Snapshot
import com.abhinavxt.debforge.data.profile.ActiveProfile
import com.abhinavxt.debforge.data.profile.DEFAULT_PROFILE_ID
import com.abhinavxt.debforge.data.profile.ProfileAccess
import com.abhinavxt.debforge.data.profile.ProfileDao
import com.abhinavxt.debforge.data.profile.ProfileRepository
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.player.AudioPlayer
import com.abhinavxt.debforge.player.AudioTrack
import com.abhinavxt.debforge.player.WidgetAction
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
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

/** A locked profile that was not passed, as the car, the widget, the tile and the media keys see it. */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class ProfileSurfacesTest {
    @get:Rule val hilt = HiltAndroidRule(this)
    @Inject lateinit var downloads: DownloadDao
    @Inject lateinit var audio: AudioPlayer
    @Inject lateinit var carLibrary: CarLibrary
    @Inject lateinit var queueStore: AudioQueueStore
    @Inject lateinit var profiles: ProfileRepository
    @Inject lateinit var active: ActiveProfile
    @Inject lateinit var access: ProfileAccess
    @Inject lateinit var dao: ProfileDao
    @Inject lateinit var resume: AudioResume
    @Inject lateinit var history: PlayHistory

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Before fun setUp() {
        app.getSharedPreferences("debforge_profile", 0).edit().clear().commit()
        hilt.inject()
    }

    @After fun tearDown() {
        audio.clear()
        // As CarSessionTest: a DataStore write left waiting for this looper would block every later test.
        repeat(20) { shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300)); Thread.sleep(20) }
    }

    /** Runs [block] on the main thread while its looper keeps going: the player posts back to it. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun onMain(block: suspend () -> Unit) {
        val job = CoroutineScope(Dispatchers.Main).async { block() }
        repeat(500) {
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
            if (job.isCompleted) {
                job.getCompletionExceptionOrNull()?.let { throw it }
                return
            }
            Thread.sleep(10)
        }
        throw AssertionError("timed out")
    }

    private suspend fun lockedKid(): Long {
        val kid = profiles.create("Kid", 1)!!
        assertTrue(profiles.setLock(kid, "1234"))
        active.set(kid)
        return kid
    }

    // A streamed episode: a local file would go through FileProvider, which keeps the first test's folders.
    private suspend fun savedQueue() = queueStore.saveQueue(Snapshot(
        QueueSnapshot(listOf(SavedTrack("ep", "t", local = false, streamUrl = "https://example.org/e.mp3"))), SavedPosition("ep", 0, 0)
    ))

    /** A finished audio download, for the lists to show. */
    private suspend fun download() = downloads.upsert(DownloadEntity(
        id = "id0", provider = ProviderId.TORBOX, filename = "t.mp3", sourceRef = "s", downloadUrl = "", host = "",
        filesize = 1, chunksAllowed = 1, state = DownloadState.COMPLETED, finalFilePath = "/nowhere/t.mp3", updatedAt = 1
    ))

    private suspend fun ids(node: String) = carLibrary.children(node)!!.map { it.mediaId }

    @Test fun theCarHidesTheProfilesOwnListsUntilItIsPassed() = onMain {
        savedQueue()
        download()
        val kid = lockedKid()
        assertEquals(listOf("music", "playlists", "podcasts"), ids("root"))
        assertEquals(emptyList<String>(), ids("continue"))
        assertEquals(listOf("favourites", "smart:recent"), ids("playlists"))
        assertEquals(emptyList<String>(), ids("smart:never"))
        assertFalse(carLibrary.play(playId("smart:never", "id0")))
        assertFalse(carLibrary.play(playId("continue", "id0")))
        // "Play music": the saved queue stays where it is.
        assertFalse(carLibrary.play(""))
        assertFalse(audio.isActive)

        profiles.unlocked(kid)
        assertEquals(listOf("continue", "music", "playlists", "podcasts"), ids("root"))
        assertEquals(listOf("favourites", "smart:recent", "smart:never"), ids("playlists"))
    }

    @Test fun widgetTileAndMediaKeysDoNotResumeUntilItIsPassed() = onMain {
        savedQueue()
        val kid = lockedKid()
        assertFalse(access.passed())
        assertFalse(audio.playFromMediaKey(WidgetAction.TOGGLE))
        // False is what sends the tile and the widget to the app.
        assertFalse(audio.playFromWidget(WidgetAction.TOGGLE))
        assertFalse(audio.restore())
        assertFalse(audio.isActive)

        profiles.unlocked(kid)
        assertTrue(access.passed())
        assertTrue(audio.restore())
    }

    /** The default profile with a screen lock that has since gone, or (for [screenLock]) is still there. */
    private suspend fun lockedDefault(screenLock: Boolean) {
        profiles.profiles.first()
        dao.setLock(DEFAULT_PROFILE_ID, true, null, null)
        org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowBiometricManager>(
            app.getSystemService(android.hardware.biometrics.BiometricManager::class.java)
        ).setCanAuthenticate(screenLock)
    }

    @Test fun aLockedDefaultProfileIsNotExemptWhileTheScreenLockIsThere() = onMain {
        savedQueue()
        download()
        lockedDefault(screenLock = true)
        assertFalse(access.passed())
        assertEquals(listOf("music", "playlists", "podcasts"), ids("root"))
        assertFalse(audio.playFromMediaKey(WidgetAction.TOGGLE))
        assertFalse(audio.playFromWidget(WidgetAction.TOGGLE))
        assertFalse(audio.restore())
    }

    @Test fun aLockedDefaultProfileIsExemptOnceTheScreenLockIsGone() = onMain {
        savedQueue()
        lockedDefault(screenLock = false)
        assertTrue(access.passed())
        assertEquals(listOf("continue", "music", "playlists", "podcasts"), ids("root"))
        assertTrue(audio.restore())
    }

    /** 25 minutes of silence: long enough for a resume spot to be kept. */
    private fun longTrack(): AudioTrack {
        val rate = 8_000
        val data = rate * 25 * 60
        val f = File(app.filesDir, "long.wav")
        f.writeBytes(
            java.nio.ByteBuffer.allocate(44 + data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".toByteArray()).putInt(36 + data).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
                .putInt(rate).putInt(rate).putShort(1).putShort(8).put("data".toByteArray()).putInt(data).array()
        )
        return AudioTrack("long", android.net.Uri.fromFile(f), "Long", null, null)
    }

    private suspend fun until(done: () -> Boolean) {
        repeat(200) { if (done()) return; kotlinx.coroutines.delay(20) }
        throw AssertionError("timed out")
    }

    /** Plays the long track, listens at minute five and closes it. Returns where it started. */
    private suspend fun listen(): Long {
        audio.play(listOf(longTrack()), 0)
        until { audio.state.value.durationMs > 0 }
        val startedAt = audio.positionNow()
        audio.seekTo(300_000)
        kotlinx.coroutines.delay(200)
        audio.clear()
        kotlinx.coroutines.delay(500)
        return startedAt
    }

    @Test fun anUnpassedProfileIsPlayedForWithoutReadingOrWritingIt() = onMain {
        val kid = lockedKid()
        resume.save(kid, "long", 600_000, 1_500_000)
        assertTrue(listen() < 60_000) // not at the kid's ten minutes
        assertEquals(600_000L, resume.get(kid, "long")?.positionMs)
        assertEquals(0, history.all().size)
    }

    @Test fun aPassedProfileResumesAndRecords() = onMain {
        val kid = lockedKid()
        profiles.unlocked(kid)
        resume.save(kid, "long", 600_000, 1_500_000)
        assertTrue(listen() >= 600_000)
        assertEquals(300_000L, resume.get(kid, "long")?.positionMs)
        assertEquals(1, history.all().size)
    }

    private fun freshAccess() = ProfileAccess(app, profiles, active, dao)
    private fun locks() = app.getSharedPreferences("debforge_profile_locks", 0)

    @Test fun theLockListIsFilledBeforeItIsFirstReadAfterAnUpgrade() = onMain {
        lockedKid()
        locks().edit().clear().commit()
        assertTrue(freshAccess().lockedNow())
        active.set(profiles.create("open", 1)!!)
        locks().edit().clear().commit()
        assertFalse(freshAccess().lockedNow())
        assertTrue(freshAccess().passedNow())
    }

    @Test fun aProfileMissingFromTheLockListCountsAsLockedExceptTheDefault() = onMain {
        val open = profiles.create("open", 1)!!
        locks().edit().clear().putStringSet("open_ids", setOf("1")).commit()
        active.set(open)
        assertTrue(freshAccess().lockedNow())
        assertFalse(freshAccess().passedNow())
        locks().edit().clear().putStringSet("open_ids", emptySet()).commit()
        active.set(DEFAULT_PROFILE_ID)
        assertFalse(freshAccess().lockedNow())
    }

    @Test fun theDefaultAndAnOpenProfileResumeAsBefore() = onMain {
        savedQueue()
        active.set(profiles.create("open", 1)!!)
        assertTrue(access.passed())
        assertTrue(audio.restore())
    }
}
