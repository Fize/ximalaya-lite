package com.shixi.client

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import android.os.Bundle
import com.shixi.protocol.Item
import com.shixi.protocol.ListeningAccess

data class PlaybackSnapshot(val queue: List<Item>, val index: Int, val positionMs: Long,
    val speed: Float, val updatedElapsedMs: Long, val manualSeekAt: Long = 0)

/** In-memory observation; durable writes use the store FIFO, not a conflating flow collector. */
object PlaybackSnapshots {
    private val mutable = MutableStateFlow<PlaybackSnapshot?>(null)
    val latest = mutable.asStateFlow()
    fun publish(snapshot: PlaybackSnapshot) { mutable.value = snapshot }
}

/** What the account needs for a VIP or paid episode; null when [access] is not an entitlement denial. */
internal fun entitlementMessage(access: ListeningAccess?, signedIn: Boolean): String? = when (access) {
    ListeningAccess.VIP_REQUIRED -> if (signedIn) "本集为 VIP 内容，开通会员后可收听" else "本集为 VIP 内容，登录会员账号后可收听"
    ListeningAccess.PAID_REQUIRED -> if (signedIn) "本集为付费内容，购买后可收听" else "本集为付费内容，登录已购买的账号后可收听"
    else -> null
}

object PlaybackItems {
    /** VIP/paid denial of the current item, or null when playback stopped for any other reason. */
    fun denied(extras: Bundle?): ListeningAccess? = when (extras?.getString("playbackDenied")) {
        ListeningAccess.VIP_REQUIRED.name -> ListeningAccess.VIP_REQUIRED
        ListeningAccess.PAID_REQUIRED.name -> ListeningAccess.PAID_REQUIRED
        else -> null
    }

    /** Queue rows with the catalogue's content type; media items themselves carry no access flag. */
    fun withAccess(rows: List<Item>, extras: Bundle): List<Item> {
        val vip = extras.getLongArray("albumVip")?.toSet().orEmpty()
        val paid = extras.getLongArray("albumPaid")?.toSet().orEmpty()
        return rows.map { when (it.id) {
            in vip -> it.copy(access = ListeningAccess.VIP_REQUIRED)
            in paid -> it.copy(access = ListeningAccess.PAID_REQUIRED)
            else -> it
        } }
    }

    fun duration(player: MediaController): Long = player.duration.takeIf { it > 0 }
        ?: player.sessionExtras.takeIf { it.getString("durationMediaId") == player.currentMediaItem?.mediaId }
            ?.getLong("durationMs")?.coerceAtLeast(0) ?: 0

    fun uri(track: Item): String = "shixi://track/${track.id}/${track.albumId}/${track.page}"

    fun mediaItem(track: Item): MediaItem = MediaItem.Builder().setMediaId("${track.id}:${track.albumId}:${track.page}")
        .setUri(uri(track))
        .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setTitle(track.title).setDisplayTitle(track.title)
            .setSubtitle("Ximalaya Lite").setArtist("").setAlbumArtist("").setArtworkUri(track.cover.takeIf { it.startsWith("https://") }?.let { android.net.Uri.parse(it) }).build()).build()

    /** Radio stations play as an HLS stream and never share the album queue. */
    fun live(kind: String, id: Long, extra: Long, title: String, subtitle: String, cover: String): MediaItem =
        MediaItem.Builder()
            .setMediaId("live:$kind:$id:$extra")
            .setUri("shixi://live/$kind/$id/$extra")
            .setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
            .setMediaMetadata(
                androidx.media3.common.MediaMetadata.Builder()
                    .setTitle(title)
                    .setDisplayTitle(title)
                    .setSubtitle(subtitle)
                    .setArtist(subtitle)
                    .setArtworkUri(cover.takeIf { it.startsWith("https://") }?.let(android.net.Uri::parse))
                    .build()
            )
            .build()

    fun isLive(media: MediaItem?): Boolean = media?.mediaId?.startsWith("live:") == true

    fun liveKey(media: MediaItem?): String = if (isLive(media)) media?.mediaId.orEmpty() else ""

    fun item(media: MediaItem): Item? {
        val parts = media.mediaId.split(":")
        val id = parts.getOrNull(0)?.toLongOrNull() ?: return null
        val album = parts.getOrNull(1)?.toLongOrNull() ?: return null
        val page = parts.getOrNull(2)?.toIntOrNull() ?: return null
        if (id <= 0 || album <= 0 || page <= 0) return null
        return Item(id, media.mediaMetadata.title?.toString().orEmpty(), false, album,
            media.mediaMetadata.artworkUri?.toString().orEmpty(), page)
    }
    /** Floating notice text. Automatic recovery is reported as progress, not as a failure. */
    fun notice(player: MediaController, signedIn: Boolean): String {
        if (!player.playWhenReady && player.sessionExtras.getString("playbackIssue").isNullOrBlank()) return ""
        entitlementMessage(denied(player.sessionExtras), signedIn)?.let { return it }
        return when (player.sessionExtras.getString("playbackRecovery")) {
            "waiting" -> "网络不可用，恢复后将自动继续播放"
            "retrying" -> "网络不稳定，正在重新连接…"
            else -> if (player.playerError != null || player.sessionExtras.getString("playbackIssue").orEmpty().isNotBlank()) "暂时无法播放，请重试" else ""
        }
    }
    fun status(player: MediaController): String {
        if (!player.sessionExtras.getBoolean("storageReady", false)) return "正在准备"
        if (player.sessionExtras.getBoolean("liveMode", false)) {
            if (player.playerError != null) return "直播连接失败，请重试"
            if (!player.playWhenReady) return "已暂停"
            return if (player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_IDLE) "正在连接直播" else "正在直播"
        }
        when (player.sessionExtras.getString("playbackRecovery")) {
            "waiting" -> return "等待网络恢复"
            "retrying" -> return "正在重新连接"
        }
        val issue = player.sessionExtras.getString("playbackIssue").orEmpty()
        denied(player.sessionExtras)?.let { return it.label }
        if (issue.isNotBlank()) return "暂时无法播放，请重试"
        if (player.playerError != null) return "播放失败，请重新连接"
        if (player.mediaItemCount == 0) return "未选择节目"
        if (player.playbackState == Player.STATE_ENDED) return if (player.sessionExtras.getBoolean("albumAfter")) "等待加载下一集" else "本专辑已播完"
        if (!player.playWhenReady) return "已暂停"
        if (player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) return "等待继续播放"
        return if (player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_IDLE) "正在加载" else "正在播放"
    }
}
