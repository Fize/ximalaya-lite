package com.shixi.client

import android.net.Uri
import android.os.SystemClock
import com.shixi.protocol.ContentApi
import com.shixi.protocol.Item
import java.io.IOException

class PlaybackAccessException : IOException("当前节目没有明确的收听权限")

/** Memory-only, short-lived addresses. Every fresh resolution rechecks the programme flags. */
class PlaybackResolver(private val tracks: (Long, Int) -> List<Item>, private val address: (Item) -> String,
    private val clock: () -> Long = SystemClock::elapsedRealtime, private val owner: () -> Any = { Unit },
    /** kind = "radio"; id = radioId; extra = bitrate. Blocking, like [address]. */
    private val liveAddress: ((String, Long, Long) -> String)? = null) {
    private data class Cached(val url: Uri, val expires: Long, val owner: Any)
    private val cache = LinkedHashMap<String, Cached>()
    private var generation = 0L
    fun resolve(uri: Uri): Uri {
        if (uri.scheme == "shixi" && uri.host == "live") return live(uri)
        if (uri.scheme != "shixi" || uri.host != "track" || uri.pathSegments.size != 3 || uri.query != null)
            throw IOException("不支持的媒体地址")
        val parts = uri.pathSegments
        val id = parts[0].toLongOrNull()?.takeIf { it > 0 } ?: throw IOException("无效节目")
        val album = parts[1].toLongOrNull()?.takeIf { it > 0 } ?: throw IOException("无效专辑")
        val page = parts[2].toIntOrNull()?.takeIf { it > 0 } ?: throw IOException("无效页码")
        val identity = owner()
        val key = uri.toString()
        val current = synchronized(this) {
            cache[key]?.takeIf { it.expires > clock() && it.owner == identity }?.let { return it.url }
            // The UI preflight just ran the same account-bound grant check for this exact item.
            PlaybackHandoff.take(key, identity)?.let { url ->
                StartupTiming.mark("handoff_used")
                if (cache.size >= 8) cache.remove(cache.keys.first())
                cache[key] = Cached(url, clock() + 120_000, identity)
                return url
            }
            generation
        }
        StartupTiming.mark("catalogue_start")
        val item = tracks(album, page).firstOrNull { it.id == id } ?: throw PlaybackAccessException()
        StartupTiming.mark("catalogue_done")
        StartupTiming.mark("authorization_start")
        val result = Uri.parse(address(item))
        StartupTiming.mark("authorization_done")
        if (result.scheme != "https" || result.host.isNullOrBlank()) throw IOException("未取得安全的播放地址")
        synchronized(this) {
            if (generation != current || owner() != identity)
                throw com.shixi.protocol.ContentAccessException(com.shixi.protocol.ListeningAccess.UNKNOWN, "账号会话已改变，请重新选择节目", sessionChanged = true)
            if (generation == current) {
                if (cache.size >= 8) cache.remove(cache.keys.first())
                cache[key] = Cached(result, clock() + 120_000, identity)
            }
        }
        return result
    }
    private fun live(uri: Uri): Uri {
        val parts = uri.pathSegments
        if (parts.size != 3 || uri.query != null) throw IOException("不支持的电台地址")
        val kind = parts[0]
        if (kind != "radio") throw IOException("不支持的电台地址")
        val id = parts[1].toLongOrNull()?.takeIf { it > 0 } ?: throw IOException("无效电台频道")
        val extra = parts[2].toLongOrNull()?.takeIf { it > 0 } ?: throw IOException("无效电台参数")
        val provider = liveAddress ?: throw IOException("电台播放暂不可用")
        val identity = owner()
        val key = uri.toString()
        synchronized(this) {
            cache[key]?.takeIf { it.expires > clock() && it.owner == identity }?.let { return it.url }
        }
        val url = Uri.parse(provider(kind, id, extra))
        if (url.scheme != "https" || url.host.isNullOrBlank()) throw IOException("未取得安全的电台地址")
        synchronized(this) {
            if (cache.size >= 8) cache.remove(cache.keys.first())
            cache[key] = Cached(url, clock() + 60_000, identity)
        }
        return url
    }

    /**
     * A single item's invalidation keeps a hand-off: it is only seconds old and was resolved for the
     * very play intent that is now preparing (that intent itself invalidates a previously failed item).
     * A full invalidation (account/session change) drops everything.
     */
    @Synchronized fun invalidate(uri: Uri?) { generation++; if (uri == null) { cache.clear(); PlaybackHandoff.clear() } else cache.remove(uri.toString()) }
    companion object {
        fun live(context: android.content.Context): PlaybackResolver { val api = AccountContentApi(context); return PlaybackResolver(api::tracks, api::resolve, owner = AccountManager.get(context)::contentIdentity) }
    }
}

/**
 * One-shot, memory-only hand-off of an address the UI preflight resolved for an explicit play,
 * so the player does not repeat the same metadata/redirect exchanges seconds later.
 * Bound to the exact media URI and content identity; expires quickly.
 */
internal object PlaybackHandoff {
    private data class Entry(val url: Uri, val owner: Any, val expires: Long)
    private const val TTL_MS = 15_000L
    private val entries = HashMap<String, Entry>()

    @Synchronized fun offer(mediaUri: String, address: String, owner: Any) {
        val url = Uri.parse(address)
        if (url.scheme != "https" || url.host.isNullOrBlank()) return
        val now = SystemClock.elapsedRealtime()
        entries.values.removeAll { it.expires <= now }
        entries[mediaUri] = Entry(url, owner, now + TTL_MS)
    }

    @Synchronized fun take(mediaUri: String, owner: Any): Uri? =
        entries.remove(mediaUri)?.takeIf { it.owner == owner && it.expires > SystemClock.elapsedRealtime() }?.url

    @Synchronized fun clear() = entries.clear()
}
