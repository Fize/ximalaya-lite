package com.shixi.client

import android.os.Handler
import android.os.SystemClock
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player

/**
 * Main-thread coordinator for automatic recovery after a playback load failure.
 *
 * A failure opens a recovery window. Inside it the item is retried with backoff
 * (1s, 2s, 4s, 8s, 15s…) from the position that failed. When the window closes the
 * ticket is kept, so a connectivity change re-opens the window and playback heals
 * without the user tapping play again.
 */
class PlaybackRecovery(private val player: Player, private val resolver: PlaybackResolver,
    private val handler: Handler, private val online: () -> Boolean, private val changed: () -> Unit) {
    private data class Ticket(val generation: Long, val mediaId: String, val position: Long)
    private var generation = 0L
    private var pending: Ticket? = null
    private var scheduled: Runnable? = null
    private var windowEnd = 0L
    var attempts = 0; private set
    var issue = ""; private set
    /** Set while [issue] is an entitlement decision rather than a playback fault. */
    var denied: com.shixi.protocol.ListeningAccess? = null; private set
    /** True while the network is missing or the retry window is paused; a network change resumes it. */
    private var waitingForNetwork = false
    /**
     * "" when no automatic recovery is pending, "retrying" while backoff attempts run, "waiting"
     * while it waits for connectivity. Either way playback heals without the user acting.
     */
    val state: String get() = when {
        pending == null -> ""
        waitingForNetwork -> "waiting"
        else -> "retrying"
    }
    private fun status(value: String, waiting: Boolean = false, access: com.shixi.protocol.ListeningAccess? = null) { issue = value; denied = access; waitingForNetwork = waiting; changed() }
    private fun now() = SystemClock.elapsedRealtime()
    fun cancel(clearIssue: Boolean = true, resetBudget: Boolean = true) {
        generation++; pending = null; scheduled?.let(handler::removeCallbacks); scheduled = null
        if (resetBudget) { attempts = 0; windowEnd = 0 }
        if (clearIssue) status("")
    }
    fun accountChanged(interrupted: Boolean = true) { cancel(); if (interrupted) status("账号会话已改变，播放已停止，请重新选择节目") }
    fun userIntent() {
        cancel()
        if (player.playerError != null) resolver.invalidate(player.currentMediaItem?.localConfiguration?.uri)
    }
    fun onError(error: PlaybackException) {
        // A paused/prepared source can fail while its playlist is being expanded.
        // Keep ExoPlayer's error for explicit-play recovery, without announcing a failed user action.
        if (!player.playWhenReady) { cancel(); return }
        val denied = generateSequence<Throwable>(error) { it.cause }.firstOrNull {
            it is PlaybackAccessException || it is com.shixi.protocol.ContentAccessException
        }
        if (denied != null) {
            cancel(); status((denied as? com.shixi.protocol.ContentAccessException)?.message?.plus("，已停止")
                ?: "当前节目无明确收听权限，已停止", access = (denied as? com.shixi.protocol.ContentAccessException)?.access)
            player.pause(); return
        }
        val recoverable = error.errorCode in setOf(PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
        if (!recoverable || !player.playWhenReady) { status("播放失败，请手动重新连接"); return }
        val id = player.currentMediaItem?.mediaId ?: return
        val active = pending
        if (active == null || active.mediaId != id) {
            scheduled?.let(handler::removeCallbacks); scheduled = null
            pending = Ticket(++generation, id, player.currentPosition.coerceAtLeast(0))
            windowEnd = now() + WINDOW_MS
            attempts = 0
        } else if (now() > windowEnd) {
            // Keep the ticket: [networkAvailable] re-opens the window on the next connectivity change.
            status("自动重连已暂停，网络恢复后会自动重试", waiting = true); return
        }
        tryPending()
    }
    fun tryPending() {
        val ticket = pending ?: return
        if (ticket.generation != generation || player.currentMediaItem?.mediaId != ticket.mediaId || !player.playWhenReady) {
            cancel(); return
        }
        if (!online()) { status("网络不可用，等待恢复后重连", waiting = true); return }
        if (player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
            status("等待音频焦点恢复"); return
        }
        if (scheduled != null) return
        if (now() > windowEnd) { status("自动重连已暂停，网络恢复后会自动重试", waiting = true); return }
        status("正在重新连接（第 ${attempts + 1} 次）")
        scheduled = Runnable {
            scheduled = null
            if (pending != ticket || ticket.generation != generation || player.currentMediaItem?.mediaId != ticket.mediaId || !player.playWhenReady) return@Runnable
            if (!online() || player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) { tryPending(); return@Runnable }
            attempts++
            resolver.invalidate(player.currentMediaItem?.localConfiguration?.uri)
            player.seekTo(ticket.position)
            player.prepare()
        }.also { handler.postDelayed(it, delayFor(attempts)) }
    }
    /** A connectivity change restarts the window even when the previous one expired. */
    fun networkAvailable() {
        if (pending == null) return
        windowEnd = now() + WINDOW_MS
        attempts = 0
        tryPending()
    }
    fun onPlaying() {
        // A healthy item closes the recovery session, so a later failure gets a fresh window.
        pending = null; windowEnd = 0; attempts = 0
        if (issue.isNotEmpty()) status("")
    }
    private fun delayFor(attempt: Int): Long = when (attempt) {
        0 -> 1_000L
        1 -> 2_000L
        2 -> 4_000L
        3 -> 8_000L
        else -> 15_000L
    }
    companion object {
        /** How long one failed item keeps retrying before waiting for a network change. */
        private const val WINDOW_MS = 60_000L
    }
}
