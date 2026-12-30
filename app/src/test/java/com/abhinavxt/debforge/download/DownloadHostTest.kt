package com.abhinavxt.debforge.download

import android.app.NotificationManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.Looper
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.download.conditions.Block
import com.abhinavxt.debforge.download.conditions.DownloadConditions
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.ProviderId
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowPowerManager
import javax.inject.Inject

class NetworkBytesTest {
    @Test fun countsFromTheStartAndAddsWhatIsLeft() {
        assertEquals(400L to 1_400L, networkBytes(atStart = 100, now = 500, remaining = 1_000))
    }

    @Test fun unknownRemainderGivesNoEstimate() {
        assertEquals(400L to null, networkBytes(atStart = 100, now = 500, remaining = 0))
    }

    @Test fun unsupportedCountersSayNothing() {
        val none = TrafficStats.UNSUPPORTED.toLong()
        assertNull(networkBytes(none, 500, 1_000))
        assertNull(networkBytes(100, none, 1_000))
    }

    @Test fun aCounterThatWentBackwardsIsZero() {
        assertEquals(0L to 10L, networkBytes(atStart = 500, now = 100, remaining = 10))
    }
}

/** The service host's wake lock, against the real runner with the engine replaced. */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class DownloadServiceWakeLockTest {
    @get:Rule val hilt = HiltAndroidRule(this)
    @Inject lateinit var runner: DownloadQueueRunner
    @Inject lateinit var dao: DownloadDao
    @Inject lateinit var settings: SettingsStore
    @Inject lateinit var conditions: DownloadConditions
    @Inject lateinit var tracker: DownloadProgressTracker

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val end = CompletableDeferred<DownloadOutcome>()
    private var controller: ServiceController<DownloadService>? = null
    private var other: DownloadQueueRunner.Session? = null

    /** Robolectric's default network is not validated, which would count as offline. */
    private fun goOnline() {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
    }

    @Before fun setUp() {
        goOnline()
        hilt.inject()
        DownloadFiles.init(context)
        ShadowPowerManager.clearWakeLocks()
        runner.download = { e -> end.await().also { dao.updateState(e.id, DownloadState.COMPLETED) } }
        runBlocking {
            dao.upsert(
                DownloadEntity(
                    id = "a", provider = ProviderId.DIRECT, filename = "a.mp4", sourceRef = "http://x/a",
                    downloadUrl = "u", host = "h", filesize = 100, chunksAllowed = 1,
                    state = DownloadState.QUEUED, createdAt = 0
                )
            )
        }
    }

    @After fun tearDown() {
        controller?.destroy()
        other?.let(runner::stop)
        end.complete(DownloadOutcome.Success)
        runBlocking { settings.setChargingOnly(false) }
    }

    private fun await(what: String, done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!done()) {
            check(System.currentTimeMillis() < deadline) { "Timed out waiting for $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    /** Robolectric is unplugged, so "charging only" blocks. Returns once the service has seen the change. */
    private fun block(on: Boolean) {
        runBlocking { settings.setChargingOnly(on) }
        await("block $on") { conditions.blocked.value == Block.NEEDS_CHARGER.takeIf { on } }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun create() = Robolectric.buildService(DownloadService::class.java).create().also { controller = it }
    private fun held() = ShadowPowerManager.getLatestWakeLock()?.isHeld == true

    private fun startHolding(): ServiceController<DownloadService> {
        val c = create().startCommand(0, 1)
        assertTrue(held())
        return c
    }

    @Test fun releasedWhenTheQueueDrains() {
        startHolding()
        end.complete(DownloadOutcome.Success)
        await("released") { !held() }
    }

    @Test fun releasedWhileBlockedAndTakenAgainAfter() {
        startHolding()
        block(true)
        await("released") { !held() }
        block(false)
        await("taken again") { held() }
    }

    private fun finishing() = tracker.update("a", 100, 100, DownloadState.DOWNLOADING, finishing = true)

    @Test fun keptWhileAFileIsFinishingThenReleasedIfStillBlocked() {
        startHolding()
        // Claiming the row writes its progress, which would replace what the test sets.
        await("claimed") { "a" in tracker.progress.value }
        finishing()
        block(true)
        assertTrue(held())
        tracker.clear("a")
        await("released") { !held() }
        finishing()
        await("taken for the join") { held() }
    }

    @Test fun finishingAfterDestroyDoesNotTakeIt() {
        val c = startHolding()
        await("claimed") { "a" in tracker.progress.value }
        block(true)
        c.destroy()
        controller = null
        finishing()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(held())
    }

    @Test fun aChangeAfterTimeoutDoesNotTakeIt() {
        val c = startHolding()
        block(true)
        c.get().onTimeout(1, 0)
        block(false)
        assertFalse(held())
    }

    @Test fun aChangeAfterDestroyDoesNotTakeIt() {
        val c = startHolding()
        block(true)
        c.destroy()
        controller = null
        block(false)
        assertFalse(held())
    }

    @Test fun releasedOnTimeout() {
        startHolding().get().onTimeout(1, 0)
        assertFalse(held())
    }

    @Test fun releasedOnDestroy() {
        startHolding().destroy()
        controller = null
        assertFalse(held())
    }

    @Test fun notTakenWhenAnotherHostRunsTheQueue() {
        other = runner.start { }
        assertNotNull(other)
        val c = create().startCommand(0, 1)
        assertFalse(held())
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
    }

    @Test fun refusedStartForegroundStopsQuietlyAndSaysSo() {
        val c = create()
        shadowOf(c.get()).setThrowInStartForeground(IllegalStateException("not allowed"))
        c.startCommand(0, 1)
        assertFalse(held())
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
        assertFalse(runner.hasLiveSession())
        val posted = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications
        assertEquals(1, posted.size)
    }
}
