package com.shixi.client

import android.os.SystemClock
import com.shixi.protocol.Item
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask

/** Short-lived public catalogue data, shared by the playlist and playback lookup.
 * Playback authorization and addresses are always checked separately. */
internal class PlaybackCatalogue(
    private val fetch: (Long, Int) -> List<Item>,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    private data class Entry(val created: Long, val task: FutureTask<List<Item>>)
    private val entries = LinkedHashMap<Pair<Long, Int>, Entry>()

    fun tracks(album: Long, page: Int): List<Item> {
        val key = album to page
        val entry = synchronized(this) {
            entries[key]?.takeIf { clock() - it.created < TTL_MS } ?: Entry(clock(), FutureTask { fetch(album, page) }).also {
                if (entries.size >= 8) entries.remove(entries.keys.first())
                entries[key] = it
            }
        }
        entry.task.run()
        try { return entry.task.get() }
        catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
            throw failure
        }
        catch (failure: Exception) {
            synchronized(this) { if (entries[key] === entry) entries.remove(key) }
            if (failure is ExecutionException) throw (failure.cause ?: failure)
            throw failure
        }
    }

    companion object {
        /** The episode list of an album barely changes while it plays; one lookup per episode is waste. */
        private const val TTL_MS = 10 * 60_000L
        @Volatile private var shared: PlaybackCatalogue? = null

        /**
         * One public catalogue per process (the player service runs in the app process), so the
         * UI's explicit-play preflight joins the player's restore prefetch instead of repeating it.
         */
        fun shared(context: android.content.Context): PlaybackCatalogue = shared ?: synchronized(this) {
            shared ?: PlaybackCatalogue(AccountContentApi(context.applicationContext)::tracks).also { shared = it }
        }
    }
}
