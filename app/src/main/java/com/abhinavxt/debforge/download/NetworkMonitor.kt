package com.abhinavxt.debforge.download

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Process-wide internet reachability. Backed by a default-network callback so
 * the engine can suspend until the user is back on a usable connection (not
 * just any network — captive portals where Wi-Fi is "connected" but blocked
 * are reported as unavailable thanks to the NET_CAPABILITY_VALIDATED check).
 *
 * Registered at construction so callers can read `online.value` synchronously
 * without worrying about cold-flow staleness — the cost is one persistent callback
 * registration for the lifetime of the process, which is the right trade for
 * a downloader app.
 */
@Singleton
class NetworkMonitor @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    // Seeded synchronously; from then on only what the callback delivers counts. Asking the manager
    // again is stale inside callbacks, and activeNetwork is null while Android blocks this app's network.
    private var caps: NetworkCapabilities? = cm.activeNetwork?.let(cm::getNetworkCapabilities)
    private var blocked = false

    private val _online = MutableStateFlow(isOnline())
    val online: StateFlow<Boolean> = _online.asStateFlow()

    /**
     * True on Wi-Fi / Ethernet / unmetered cellular — the "Wi-Fi only" rule.
     * Uses NOT_METERED rather than TRANSPORT_WIFI so metered hotspots count as
     * mobile data, which is what users mean.
     */
    private val _unmetered = MutableStateFlow(isUnmetered())
    val unmetered: StateFlow<Boolean> = _unmetered.asStateFlow()

    init {
        // onAvailable is not needed: capabilities and blocked status always follow it. On a Wi-Fi to
        // mobile handover the old values stay until those arrive, so it doesn't blink offline.
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                caps = networkCapabilities
                publish()
            }
            // Doze and background limits: without this, "blocked" is never seen to end.
            override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
                this@NetworkMonitor.blocked = blocked
                publish()
            }
            // Only sent when no other default network took over.
            override fun onLost(network: Network) {
                caps = null
                blocked = false
                publish()
            }
        })
    }

    private fun publish() {
        _online.value = isOnline()
        _unmetered.value = isUnmetered()
    }

    private fun isOnline(): Boolean = !blocked && caps?.let {
        it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } == true

    private fun isUnmetered(): Boolean =
        !blocked && caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
}
