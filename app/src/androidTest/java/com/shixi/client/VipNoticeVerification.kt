package com.shixi.client

import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.shixi.protocol.ContentAccessException
import com.shixi.protocol.Item
import com.shixi.protocol.ListeningAccess
import kotlinx.coroutines.*
import java.util.concurrent.TimeUnit

/** Player episode list marks VIP episodes; a VIP denial says so and stays closed once dismissed. */
class VipNoticeVerification : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    private fun <T> main(block: () -> T): T {
        var value: T? = null; var error: Throwable? = null
        runOnMainSync { try { value = block() } catch (t: Throwable) { error = t } }
        error?.let { throw it }; @Suppress("UNCHECKED_CAST") return value as T
    }
    private fun waitFor(label: String, block: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (System.nanoTime() < end) { if (block()) return; Thread.sleep(50) }
        error(label)
    }
    private fun nodes(label: String): List<AccessibilityNodeInfo> {
        if (android.os.Build.VERSION.SDK_INT >= 33) uiAutomation.clearCache()
        val out = mutableListOf<AccessibilityNodeInfo>()
        fun visit(n: AccessibilityNodeInfo?) { if (n == null) return; if (n.text?.toString() == label || n.contentDescription?.toString() == label) out.add(n); repeat(n.childCount) { visit(n.getChild(it)) } }
        visit(uiAutomation.rootInActiveWindow); return out
    }
    private fun click(vararg labels: String) = waitFor("click ${labels.joinToString()}") {
        labels.any { label -> nodes(label).any { n ->
            var a: AccessibilityNodeInfo? = n; var ok = false
            while (a != null && !ok) { if (a.isClickable) ok = a.performAction(AccessibilityNodeInfo.ACTION_CLICK); a = a.parent }
            ok
        } }
    }
    private fun staysClosed(text: String) {
        waitFor("closed: $text") { nodes(text).isEmpty() }
        repeat(20) { Thread.sleep(100); check(nodes(text).isEmpty()) { "notice came back: $text" } }
    }
    private fun dismiss() = click("Dismiss", "关闭")

    override fun onStart() {
        val out = Bundle(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val field = AccountManager::class.java.getDeclaredField("instance").apply { isAccessible = true }
        val original = field.get(null); var controller: MediaController? = null; var activity: android.app.Activity? = null
        try {
            val guest = AccountManager(object : AccountGateway {
                override fun send(mobile: String) { error("no SMS") }
                override fun login(mobile: String, code: String): AccountSession = error("no login")
                override fun check(s: AccountSession) = true
                override fun refresh(s: AccountSession) = s
            }, object : SessionStore {
                override fun read(): AccountSession? = null
                override fun write(s: AccountSession) {}
                override fun clear() {}
            }, targetContext.getSharedPreferences("vip-notice-only", 0), 0, scope)
            field.set(null, guest)
            controller = main { MediaController.Builder(targetContext, SessionToken(targetContext, android.content.ComponentName(targetContext, PlaybackService::class.java))).buildAsync() }.get(20, TimeUnit.SECONDS)
            val player = controller!!
            waitFor("storage ready") { main { player.sessionExtras.getBoolean("storageReady") } }
            val service = main { PlaybackService.active!! }
            fun member(name: String) = service.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(service)
            val queue = main { member("albumQueue") as AlbumPlaybackQueue }
            main {
                queue.javaClass.getDeclaredField("fetch").apply { isAccessible = true }.set(queue, { album: Long, page: Int ->
                    (1..5).map { Item(it.toLong(), "测试节目$it", it < 3, album, page = page, access = if (it < 3) ListeningAccess.FREE else if (it == 5) ListeningAccess.PAID_REQUIRED else ListeningAccess.VIP_REQUIRED) }
                })
                // The playing item comes from a restored record, which carries no access flag.
                player.setMediaItems(listOf(PlaybackItems.mediaItem(Item(3, "测试节目3", albumId = 777))), 0, 0)
            }
            activity = startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            click("打开播放器", "测试节目3")
            click("选集")
            waitFor("two VIP and one paid badge") { nodes("VIP").size == 2 && nodes("付费").size == 1 && nodes("测试节目5").isNotEmpty() }
            uiAutomation.takeScreenshot()?.let { b -> java.io.File(targetContext.externalCacheDir, "vip-list.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }

            val locked = entitlementMessage(ListeningAccess.VIP_REQUIRED, signedIn = false)!!
            click("测试节目4")
            waitFor("VIP prompt") { nodes(locked).isNotEmpty() && nodes("登录").isNotEmpty() }
            uiAutomation.takeScreenshot()?.let { b -> java.io.File(targetContext.externalCacheDir, "vip-prompt.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
            main { check(PlaybackItems.item(player.currentMediaItem!!)!!.id == 3L) }
            dismiss(); staysClosed(locked)
            // An explicit new tap may prompt again.
            click("选集"); click("测试节目4")
            waitFor("prompt after a new tap") { nodes(locked).isNotEmpty() }
            dismiss(); staysClosed(locked)

            // The service path (next episode, auto-advance): a paid denial of a catalogue VIP episode reads as VIP.
            val engine = main { member("engine") as ExoPlayer }
            val recovery = main { member("recovery") as PlaybackRecovery }
            main {
                engine.stop(); engine.playWhenReady = true
                recovery.onError(PlaybackException("fixture", ContentAccessException(ListeningAccess.PAID_REQUIRED), PlaybackException.ERROR_CODE_IO_UNSPECIFIED))
                check(!engine.playWhenReady)
            }
            waitFor("service VIP prompt") { nodes(locked).isNotEmpty() && nodes("重试").isEmpty() }
            dismiss(); staysClosed(locked)
            click("收起"); staysClosed(locked)
            out.putString("result", "PASS VIP/paid badges in the player list, VIP prompt on tap and on service denial, closed notices stay closed")
            finish(-1, out)
        } catch (t: Throwable) {
            val labels = mutableListOf<String>()
            fun visit(n: AccessibilityNodeInfo?) { if (n == null) return; if (n.text != null || n.contentDescription != null) labels.add("${n.text}|${n.contentDescription}"); repeat(n.childCount) { visit(n.getChild(it)) } }
            visit(uiAutomation.rootInActiveWindow)
            out.putString("visible", labels.joinToString().take(2000)); out.putString("failure", t.stackTraceToString()); finish(0, out)
        } finally {
            activity?.let { main { it.finish() } }; controller?.let { main { it.pause(); it.release() } }
            field.set(null, original); scope.cancel()
        }
    }
}
