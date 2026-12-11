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
