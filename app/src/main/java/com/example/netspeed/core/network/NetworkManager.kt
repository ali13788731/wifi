package com.example.netspeed.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Discovers and tracks the Wi-Fi and cellular [Network] objects.
 *
 * Two kinds of callbacks are used:
 *  - passive (registerNetworkCallback): always on, only observes. Never forces a radio up.
 *  - active  (requestNetwork): held only while a download is running (see [acquire]).
 *    This is what asks Android to bring cellular up/keep it up while Wi-Fi is the default.
 *
 * Android does not let an app enable mobile data itself; if the user has it off,
 * the cellular state simply stays unavailable until they turn it on.
 */
@Singleton
class NetworkManager @Inject constructor(
    @ApplicationContext context: Context
) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    private val _state = MutableStateFlow(
        DualState(NetState(NetKind.WIFI), NetState(NetKind.MOBILE))
    )
    val state: StateFlow<DualState> = _state.asStateFlow()

    private val passive = mutableListOf<ConnectivityManager.NetworkCallback>()
    private val active = mutableListOf<ConnectivityManager.NetworkCallback>()
    private var leases = 0
    private var monitoring = false

    private fun transportOf(kind: NetKind) =
        if (kind == NetKind.WIFI) NetworkCapabilities.TRANSPORT_WIFI
        else NetworkCapabilities.TRANSPORT_CELLULAR

    private fun request(kind: NetKind) = NetworkRequest.Builder()
        .addTransportType(transportOf(kind))
        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .build()

    private fun update(kind: NetKind, f: (NetState) -> NetState) {
        _state.update { s ->
            if (kind == NetKind.WIFI) s.copy(wifi = f(s.wifi)) else s.copy(mobile = f(s.mobile))
        }
    }

    private fun apply(kind: NetKind, network: Network, caps: NetworkCapabilities) {
        update(kind) {
            it.copy(
                network = network,
                available = true,
                connected = caps.hasTransport(transportOf(kind)) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
                ssid = if (kind == NetKind.WIFI) ssidOf(caps) else null
            )
        }
    }

    private fun callbackFor(kind: NetKind) = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            update(kind) { it.copy(available = true, network = network) }
            // Fill in the capabilities right away so a reconnected network is usable immediately.
            cm.getNetworkCapabilities(network)?.let { apply(kind, network, it) }
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
            apply(kind, network, caps)

        override fun onLost(network: Network) {
            update(kind) {
                if (it.network == network) NetState(kind) else it
            }
            // another network of the same kind may still be up (e.g. Wi-Fi roaming): pick it up at once
            resync(except = network)
        }
    }

    private fun ssidOf(caps: NetworkCapabilities): String? {
        if (Build.VERSION.SDK_INT < 29) return null
        val raw = (caps.transportInfo as? WifiInfo)?.ssid ?: return null
        // Without location permission Android returns "<unknown ssid>".
        return raw.trim('"').takeIf { it.isNotBlank() && it != "<unknown ssid>" }
    }

    private var fgCallback: ConnectivityManager.NetworkCallback? = null

    /**
     * While the app is on screen, ask Android to keep cellular up even though Wi-Fi is the default network.
     * Without this Android often tears the mobile network down once Wi-Fi is connected, so the app would
     * show "mobile data off" although it is switched on. It costs no data: it only keeps the radio ready.
     */
    @Synchronized
    fun setForeground(on: Boolean) {
        if (on) {
            startMonitoring()
            resync()
            if (fgCallback != null) return
            val cb = callbackFor(NetKind.MOBILE)
            try {
                cm.requestNetwork(request(NetKind.MOBILE), cb)
                fgCallback = cb
            } catch (_: SecurityException) {
            } catch (_: RuntimeException) {
            }
        } else {
            fgCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
            fgCallback = null
        }
    }

    /**
     * Re-reads every network Android currently knows and fixes the state. Callbacks can be missed when
     * Wi-Fi and mobile data are switched on at nearly the same moment or while the app was in the background.
     * A network does not need to be "validated": Android's own check often fails in some countries although
     * the connection works, so only the transport and the INTERNET capability count.
     */
    @Suppress("DEPRECATION")
    fun resync(except: Network? = null) {
        val nets = try { cm.allNetworks.filter { it != except } } catch (_: Throwable) { return }
        NetKind.values().forEach { kind ->
            val found = nets.mapNotNull { n ->
                cm.getNetworkCapabilities(n)
                    ?.takeIf { it.hasTransport(transportOf(kind)) && it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) }
                    ?.let { n to it }
            }
            val best = found.firstOrNull { it.second.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) } ?: found.firstOrNull()
            if (best != null) apply(kind, best.first, best.second)
            else update(kind) { NetState(kind) }
        }
    }

    /** Start passive observation. Safe to call many times. */
    @Synchronized
    fun startMonitoring() {
        if (monitoring) return
        monitoring = true
        NetKind.values().forEach { kind ->
            val cb = callbackFor(kind)
            try {
                cm.registerNetworkCallback(request(kind), cb)
                passive += cb
            } catch (_: SecurityException) {
            }
        }
        resync()
    }

    /**
     * Ask Android to keep both transports up for a download. Reference counted;
     * every call must be paired with [release].
     */
    @Synchronized
    fun acquire() {
        startMonitoring()
        if (leases++ > 0) return
        NetKind.values().forEach { kind ->
            val cb = callbackFor(kind)
            try {
                cm.requestNetwork(request(kind), cb)
                active += cb
            } catch (_: SecurityException) {
            } catch (_: RuntimeException) {
                // e.g. too many outstanding requests
            }
        }
    }

    @Synchronized
    fun release() {
        if (leases == 0) return
        if (--leases > 0) return
        active.forEach { runCatching { cm.unregisterNetworkCallback(it) } }
        active.clear()
    }
}
