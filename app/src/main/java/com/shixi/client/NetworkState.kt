package com.shixi.client

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** Validated-internet checks shared by the player service and the explicit-play preflight. */
internal object NetworkState {
    private fun usable(caps: NetworkCapabilities?): Boolean = caps != null &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

    fun online(connectivity: ConnectivityManager): Boolean =
        connectivity.activeNetwork?.let { usable(connectivity.getNetworkCapabilities(it)) } == true

    private var defaultNetwork: Network? = null
    private var observed = false

    /**
     * Bumped whenever the default network is lost or replaced. Pooled connections opened on the
     * previous network are dead, but an HTTP/2 connection still looks healthy to OkHttp, so the
     * next request waited out the read timeout (~25 s of buffering after the network returned).
     */
    @Volatile var generation = 0
        private set

    /** The default network is now [network]; true when it differs from the previous one. */
    fun defaultNetworkChanged(network: Network): Boolean = synchronized(this) {
        // The first report after start is the network the pools were opened on, not a change.
        if (!observed) { observed = true; defaultNetwork = network; return false }
        if (network == defaultNetwork) return false
        defaultNetwork = network
        generation++
        true
    }

    /** Only the current default counts: a late loss of an already replaced network changes nothing. */
    fun defaultNetworkLost(network: Network): Boolean = synchronized(this) {
        if (network != defaultNetwork) return false
        observed = true
        defaultNetwork = null
        generation++
        true
    }

    /**
     * A default network that claims internet access, validated or not. Many networks (common in
     * mainland China, where the platform's connectivity probe is unreachable) work fine without
     * ever being marked VALIDATED, so automatic recovery must not wait for that flag; it only
     * waits while there is no network at all, and its own bounded retry window stops the rest.
     */
    fun connected(connectivity: ConnectivityManager): Boolean =
        connectivity.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true

    /**
     * Right after the app returns to the foreground the default network is often still
     * reconnecting or being re-validated. Wait briefly for it instead of failing the first
     * request. Returns whether a validated network is available; callers still try when it is
     * not, because some networks work without ever being validated.
     */
    suspend fun awaitOnline(context: Context, timeoutMs: Long): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return true
        if (online(connectivity)) return true
        if (timeoutMs <= 0) return false
        val ready = CompletableDeferred<Unit>()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { if (usable(caps)) ready.complete(Unit) }
        }
        val registered = runCatching { connectivity.registerDefaultNetworkCallback(callback) }.isSuccess
        try {
            return withTimeoutOrNull(timeoutMs) { ready.await() } != null || online(connectivity)
        } finally {
            if (registered) runCatching { connectivity.unregisterNetworkCallback(callback) }
        }
    }
}
