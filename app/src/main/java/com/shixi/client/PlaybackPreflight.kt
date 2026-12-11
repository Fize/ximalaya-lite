package com.shixi.client

import android.content.Context
import android.os.SystemClock
import com.shixi.protocol.ContentAccessException
import com.shixi.protocol.ContentServiceException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.IOException

/**
 * Policy for the network work the UI does before an explicit play (locate + grant check).
 *
 * Transport faults are retried with a short backoff, waiting for a validated network first,
 * within one bounded budget. Entitlement denials and service answers are final and surface at once.
 */
internal object PlaybackPreflight {
    private val RETRY_DELAYS_MS = longArrayOf(1_000, 2_500)
    /** Whole user operation, including network waits and retries. */
    private const val BUDGET_MS = 25_000L
    private const val NETWORK_WAIT_MS = 4_000L

    fun transient(failure: Throwable): Boolean =
        failure is IOException && failure !is ContentAccessException && failure !is ContentServiceException

    suspend fun <T> run(context: Context, block: suspend () -> T): T {
        val started = SystemClock.elapsedRealtime()
        fun left() = BUDGET_MS - (SystemClock.elapsedRealtime() - started)
        var attempt = 0
        StartupTiming.begin("preflight")
        while (true) {
            if (!NetworkState.awaitOnline(context, minOf(NETWORK_WAIT_MS, left()))) StartupTiming.mark("preflight_network_unvalidated")
            try {
                return block().also { StartupTiming.mark("preflight_done") }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                StartupTiming.mark("preflight_failed_${failure.javaClass.simpleName}")
                val wait = RETRY_DELAYS_MS.getOrNull(attempt)
                if (wait == null || !transient(failure) || left() - wait <= 0) throw failure
                attempt++
                StartupTiming.mark("preflight_retry_$attempt")
                delay(wait)
            }
        }
    }
}
