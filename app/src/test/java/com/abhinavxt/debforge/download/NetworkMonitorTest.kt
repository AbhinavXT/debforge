package com.abhinavxt.debforge.download

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

/** The state follows what the default-network callback delivers. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class NetworkMonitorTest {
    private val wifi = ShadowNetwork.newInstance(1)
    private val mobile = ShadowNetwork.newInstance(2)
    private lateinit var monitor: NetworkMonitor
    private lateinit var callback: ConnectivityManager.NetworkCallback

    @Before fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val cm = app.getSystemService(ConnectivityManager::class.java)
        // Nothing is reachable at start, as for a process started while blocked.
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps())
        monitor = NetworkMonitor(app)
        callback = shadowOf(cm).networkCallbacks.single()
    }

    private fun caps(vararg has: Int): NetworkCapabilities = ShadowNetworkCapabilities.newInstance()
        .also { c -> has.forEach { shadowOf(c).addCapability(it) } }

    private val internet = NetworkCapabilities.NET_CAPABILITY_INTERNET
    private val validated = NetworkCapabilities.NET_CAPABILITY_VALIDATED
    private val free = NetworkCapabilities.NET_CAPABILITY_NOT_METERED

    private fun check(online: Boolean, unmetered: Boolean) =
        assertEquals(online to unmetered, monitor.online.value to monitor.unmetered.value)

    @Test fun blockedThenUnblocked() {
        callback.onCapabilitiesChanged(wifi, caps(internet, validated, free))
        check(true, true)
        callback.onBlockedStatusChanged(wifi, true)
        check(false, false)
        // A capabilities change while blocked doesn't undo the block.
        callback.onCapabilitiesChanged(wifi, caps(internet, validated, free))
        check(false, false)
        callback.onBlockedStatusChanged(wifi, false)
        check(true, true)
    }

    @Test fun lostThenBack() {
        callback.onCapabilitiesChanged(wifi, caps(internet, validated, free))
        callback.onBlockedStatusChanged(wifi, true)
        callback.onLost(wifi)
        check(false, false)
        callback.onCapabilitiesChanged(wifi, caps(internet, validated, free))
        check(true, true)
    }

    @Test fun handoverToMobileStaysOnline() {
        callback.onCapabilitiesChanged(wifi, caps(internet, validated, free))
        callback.onAvailable(mobile)
        check(true, true)
        callback.onCapabilitiesChanged(mobile, caps(internet, validated))
        callback.onBlockedStatusChanged(mobile, false)
        check(true, false)
    }

    @Test fun aCaptivePortalIsNotOnlineUntilValidated() {
        callback.onCapabilitiesChanged(wifi, caps(internet, free))
        check(false, true)
        callback.onCapabilitiesChanged(wifi, caps(internet, validated, free))
        check(true, true)
    }
}
