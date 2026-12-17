package com.shixi.client

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** What the updater is doing; the settings group, sheet and banner render this. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data object AheadOfChannel : UpdateState
    data class Available(val candidate: UpdateCandidate) : UpdateState
    data class Downloading(val candidate: UpdateCandidate, val progress: Float) : UpdateState
    data class Ready(val candidate: UpdateCandidate) : UpdateState
    data class Installing(val candidate: UpdateCandidate) : UpdateState
    data class Failed(val message: String, val candidate: UpdateCandidate? = null) : UpdateState
}

private sealed interface Listing {
    data object Unchanged : Listing
    data class Body(val etag: String?, val text: String) : Listing
}

/** Thrown for faults worth retrying later (network, timeouts); everything else is final for this attempt. */
class UpdateNetworkException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Checks GitHub Releases, downloads and verifies the APK, and hands it to [PackageInstaller].
 * Process-wide so background workers and the UI share one state.
 */
object AppUpdater {
    const val CHECK_INTERVAL_HOURS = 24L
    /** Cold starts and periodic runs share this throttle; a manual check ignores it. */
    const val THROTTLE_MS = 6 * 60 * 60 * 1000L
    private const val PREFS = "updates"
    private const val ACTION_INSTALL_STATUS = "com.shixi.client.UPDATE_INSTALL_STATUS"

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private val lock = Mutex()
    @Volatile private var restored = false
    /** The "downloaded, install?" prompt shows once per process. */
    @Volatile var offeredInThisProcess = false

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(0, TimeUnit.SECONDS).build()
    }

    // ---- settings -------------------------------------------------------------------------

    val supported: Boolean get() = BuildConfig.UPDATES_ENABLED

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun autoUpdate(context: Context): Boolean = prefs(context).getBoolean("auto", true)
    fun wifiOnly(context: Context): Boolean = prefs(context).getBoolean("wifiOnly", true)
    fun channel(context: Context): UpdateChannel =
        UpdateChannel.of(prefs(context).getString("channel", null)) ?: UpdateChannel.defaultFor(currentVersionName(context))

    fun setAutoUpdate(context: Context, value: Boolean) { prefs(context).edit().putBoolean("auto", value).apply(); UpdateWork.schedule(context) }
    fun setWifiOnly(context: Context, value: Boolean) { prefs(context).edit().putBoolean("wifiOnly", value).apply() }
    fun setChannel(context: Context, value: UpdateChannel) {
        if (value == channel(context)) return
        // A different channel invalidates the cached listing and any offer from the old channel.
        prefs(context).edit().putString("channel", value.key).remove("etag").remove("feedEtag").remove("candidate").remove("ignored").apply()
        clearDownloads(context)
        _state.value = UpdateState.Idle
        UpdateWork.checkNow(context)
    }
    fun ignore(context: Context, candidate: UpdateCandidate) {
        prefs(context).edit().putLong("ignored", candidate.manifest.versionCode).remove("candidate").apply()
        clearDownloads(context)
        _state.value = UpdateState.UpToDate
    }
    fun lastCheckAt(context: Context): Long = prefs(context).getLong("lastCheck", 0)

    fun currentVersionCode(context: Context): Long = PackageInfoCompat.getLongVersionCode(installedInfo(context, 0))
    fun currentVersionName(context: Context): String = installedInfo(context, 0).versionName.orEmpty()

    // ---- lifecycle ------------------------------------------------------------------------

    /** Restores a pending offer or verified download, and drops one the device has already installed. */
    fun restore(context: Context) {
        if (restored) return
        restored = true
        val stored = prefs(context).getString("candidate", null)?.let(UpdateCandidate::fromJson)
        if (stored == null || stored.manifest.versionCode <= currentVersionCode(context)) {
            prefs(context).edit().remove("candidate").remove("verified").apply()
            clearDownloads(context)
            return
        }
        val file = apkFile(context, stored)
        _state.value = if (prefs(context).getLong("verified", 0) == stored.manifest.versionCode && file.length() == stored.manifest.size)
            UpdateState.Ready(stored) else UpdateState.Available(stored)
    }

    // ---- check ----------------------------------------------------------------------------

    /**
     * Returns the candidate when one is newer than the running build. [manual] bypasses the
     * auto-update switch and the throttle. Network faults throw [UpdateNetworkException].
     */
    suspend fun check(context: Context, manual: Boolean): UpdateCandidate? = lock.withLock {
        restore(context)
        if (!supported) return null
        val prefs = prefs(context)
        if (!manual && (!autoUpdate(context) || System.currentTimeMillis() - lastCheckAt(context) < THROTTLE_MS)) return (state.value as? UpdateState.Available)?.candidate
        when (state.value) { is UpdateState.Downloading, is UpdateState.Installing -> return null; else -> Unit }
        val previous = state.value
        if (manual) _state.value = UpdateState.Checking
        try {
            val channel = channel(context)
            val current = currentVersionCode(context)
            val request = Request.Builder().url("${BuildConfig.UPDATE_API}?per_page=20")
                .header("Accept", "application/vnd.github+json").header("User-Agent", "ximalaya-lite-updater")
                .apply { prefs.getString("etag", null)?.let { header("If-None-Match", it) } }.build()
            // Unauthenticated REST calls share 60/hour per IP; users behind a shared exit (NAT,
            // proxies) can find it exhausted. The Atom feed on github.com does not count against it.
            var feed = false
            val listing = withContext(Dispatchers.IO) {
                val api = http.newCall(request).execute().use { response ->
                    when {
                        response.code == 304 -> Listing.Unchanged
                        response.isSuccessful -> Listing.Body(response.header("ETag"), response.body.string())
                        response.code == 429 || response.code == 403 && response.header("x-ratelimit-remaining") == "0" -> null
                        response.code == 403 || response.code >= 500 -> throw UpdateNetworkException("更新服务暂时不可用（${response.code}）")
                        else -> throw IOException("检查更新失败（${response.code}）")
                    }
                }
                api ?: run {
                    feed = true
                    val feedRequest = Request.Builder().url(BuildConfig.UPDATE_FEED).header("User-Agent", "ximalaya-lite-updater")
                        .apply { prefs.getString("feedEtag", null)?.let { header("If-None-Match", it) } }.build()
                    try {
                        http.newCall(feedRequest).execute().use { response ->
                            when {
                                response.code == 304 -> Listing.Unchanged
                                response.isSuccessful -> Listing.Body(response.header("ETag"), response.body.string())
                                else -> throw UpdateNetworkException("更新服务暂时不可用（${response.code}）")
                            }
                        }
                    } catch (e: UpdateNetworkException) { throw e } catch (e: IOException) { throw UpdateNetworkException("网络错误", e) }
                }
            }
            prefs.edit().putLong("lastCheck", System.currentTimeMillis()).apply()
            if (listing !is Listing.Body) {
                // Nothing changed on GitHub since the last listing; keep what that one decided.
                _state.value = when (previous) { is UpdateState.Checking, is UpdateState.Failed, UpdateState.Idle -> stateForStored(context) ?: UpdateState.UpToDate; else -> previous }
                return (state.value as? UpdateState.Available)?.candidate ?: (state.value as? UpdateState.Ready)?.candidate
            }
            val found = if (!feed) {
                val releases = UpdatePolicy.parseReleases(listing.text, allowHttp = BuildConfig.DEBUG && BuildConfig.UPDATE_API.startsWith("http://"))
                UpdatePolicy.eligible(releases, channel).mapNotNull { release ->
                    val text = fetchText(release.assets.getValue(UpdatePolicy.MANIFEST_ASSET)) ?: return@mapNotNull null
                    UpdatePolicy.parseManifest(text)?.let { release to it }
                }
            } else {
                UpdatePolicy.parseFeed(listing.text, BuildConfig.UPDATE_FEED.removeSuffix(".atom") + "/download").take(UpdatePolicy.FEED_LOOKUPS).mapNotNull { release ->
                    val text = fetchText(release.assets.getValue(UpdatePolicy.MANIFEST_ASSET)) ?: return@mapNotNull null
                    UpdatePolicy.parseManifest(text)?.let { UpdatePolicy.completeFeedRelease(release, it) to it }
                }
            }
            val decision = UpdatePolicy.decide(found, channel, current, Build.VERSION.SDK_INT, prefs.getLong("ignored", 0))
            // Store the ETag only after the listing was fully evaluated, so a failed manifest fetch is retried.
            listing.etag?.let { prefs.edit().putString(if (feed) "feedEtag" else "etag", it).apply() }
            when (decision) {
                is UpdateDecision.Offer -> {
                    val stored = prefs.getString("candidate", null)?.let(UpdateCandidate::fromJson)
                    if (stored?.manifest != decision.candidate.manifest) {
                        prefs.edit().putString("candidate", decision.candidate.toJson()).remove("verified").apply()
                        clearDownloads(context, keep = decision.candidate)
                    }
                    _state.value = stateForStored(context) ?: UpdateState.Available(decision.candidate)
                    return decision.candidate
                }
                UpdateDecision.AheadOfChannel -> { prefs.edit().remove("candidate").apply(); _state.value = UpdateState.AheadOfChannel }
                UpdateDecision.UpToDate -> { prefs.edit().remove("candidate").apply(); _state.value = UpdateState.UpToDate }
            }
            return null
        } catch (e: CancellationException) { _state.value = previous; throw e }
        catch (e: Exception) {
            val network = e is UpdateNetworkException || (e is IOException && e.message?.startsWith("检查更新失败") != true)
            _state.value = if (manual) UpdateState.Failed(if (network) "无法连接更新服务器，请稍后重试" else e.message ?: "检查更新失败") else previous
            throw if (network) (e as? UpdateNetworkException ?: UpdateNetworkException("网络错误", e)) else e
        }
    }

    private fun stateForStored(context: Context): UpdateState? {
        val stored = prefs(context).getString("candidate", null)?.let(UpdateCandidate::fromJson) ?: return null
        return if (prefs(context).getLong("verified", 0) == stored.manifest.versionCode && apkFile(context, stored).length() == stored.manifest.size)
            UpdateState.Ready(stored) else UpdateState.Available(stored)
    }

    private fun fetchText(url: String): String? = try {
        http.newCall(Request.Builder().url(url).header("User-Agent", "ximalaya-lite-updater").build()).execute().use { r ->
            if (r.isSuccessful) r.body.string() else if (r.code >= 500 || r.code == 429) throw UpdateNetworkException("下载更新信息失败（${r.code}）") else null
        }
    } catch (e: UpdateNetworkException) { throw e } catch (e: IOException) { throw UpdateNetworkException("下载更新信息失败", e) }

    // ---- download and verify ----------------------------------------------------------------

    private fun updatesDir(context: Context) = File(context.cacheDir, "updates").apply { mkdirs() }
    private fun apkFile(context: Context, c: UpdateCandidate) = File(updatesDir(context), "${c.manifest.versionCode}.apk")
    private fun clearDownloads(context: Context, keep: UpdateCandidate? = null) {
        updatesDir(context).listFiles()?.forEach { if (keep == null || !it.name.startsWith("${keep.manifest.versionCode}.")) it.delete() }
    }

    /** Downloads (resuming a partial file) and verifies the stored candidate. Network faults throw [UpdateNetworkException]. */
    suspend fun download(context: Context): UpdateCandidate? = lock.withLock {
        restore(context)
        val candidate = when (val s = state.value) {
            is UpdateState.Available -> s.candidate
            is UpdateState.Failed -> s.candidate ?: return null
            is UpdateState.Ready -> return s.candidate
            else -> prefs(context).getString("candidate", null)?.let(UpdateCandidate::fromJson) ?: return null
        }
        val target = apkFile(context, candidate)
        if (prefs(context).getLong("verified", 0) == candidate.manifest.versionCode && target.length() == candidate.manifest.size) {
            _state.value = UpdateState.Ready(candidate); return candidate
        }
        val part = File(target.path + ".part")
        try {
            _state.value = UpdateState.Downloading(candidate, if (candidate.manifest.size > 0) part.length().toFloat() / candidate.manifest.size else 0f)
            withContext(Dispatchers.IO) {
                if (part.length() > candidate.manifest.size) part.delete()
                val offset = part.length()
                val request = Request.Builder().url(candidate.apkUrl).header("User-Agent", "ximalaya-lite-updater")
                    .apply { if (offset > 0) header("Range", "bytes=$offset-") }.build()
                try {
                    http.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) throw if (response.code >= 500 || response.code == 429) UpdateNetworkException("下载失败（${response.code}）") else IOException("下载失败（${response.code}）")
                        val append = offset > 0 && response.code == 206
                        var written = if (append) offset else 0L
                        var lastEmit = 0L
                        java.io.FileOutputStream(part, append).use { out ->
                            response.body.byteStream().use { input ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    val n = input.read(buffer); if (n < 0) break
                                    out.write(buffer, 0, n); written += n
                                    if (written > candidate.manifest.size) throw IOException("安装包大小与更新信息不符")
                                    if (SystemClock.elapsedRealtime() - lastEmit > 250) {
                                        lastEmit = SystemClock.elapsedRealtime()
                                        _state.value = UpdateState.Downloading(candidate, written.toFloat() / candidate.manifest.size)
                                    }
                                }
                            }
                        }
                    }
                } catch (e: IOException) {
                    throw if (e.message?.let { it.startsWith("下载失败") || it.startsWith("安装包") } == true) e else UpdateNetworkException("下载中断", e)
                }
                if (part.length() != candidate.manifest.size) throw UpdateNetworkException("下载未完成")
                _state.value = UpdateState.Downloading(candidate, 1f)
                verify(context, candidate, part)
                target.delete()
                if (!part.renameTo(target)) throw IOException("无法保存安装包")
            }
            prefs(context).edit().putLong("verified", candidate.manifest.versionCode).apply()
            _state.value = UpdateState.Ready(candidate)
            return candidate
        } catch (e: CancellationException) { _state.value = UpdateState.Available(candidate); throw e }
        catch (e: UpdateNetworkException) { _state.value = UpdateState.Failed("下载中断，将在网络恢复后继续", candidate); throw e }
        catch (e: Exception) {
            // A verification failure means the file is wrong, not the connection: start over next time.
            part.delete(); target.delete()
            _state.value = UpdateState.Failed(e.message ?: "下载失败", candidate)
            throw e
        }
    }

    /** Hash, package identity and signing certificate must all match before the APK is kept. */
    private fun verify(context: Context, candidate: UpdateCandidate, file: File) {
        val digest = MessageDigest.getInstance("SHA-256").let { md ->
            file.inputStream().use { input -> val buffer = ByteArray(64 * 1024); while (true) { val n = input.read(buffer); if (n < 0) break; md.update(buffer, 0, n) } }
            md.digest().joinToString("") { "%02x".format(it) }
        }
        if (digest != candidate.manifest.sha256) throw IOException("安装包校验失败（SHA-256 不匹配）")
        candidate.sumsUrl?.let { url -> fetchText(url)?.let { sums ->
            val listed = UpdatePolicy.sumFor(sums, candidate.manifest.apk)
            if (listed != null && listed != digest) throw IOException("安装包校验失败（与 SHA256SUMS 不一致）")
        } }
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val archive = pm.getPackageArchiveInfo(file.path, SIGNER_FLAGS) ?: throw IOException("安装包无法解析")
        if (archive.packageName != context.packageName) throw IOException("安装包不属于本应用")
        if (PackageInfoCompat.getLongVersionCode(archive) != candidate.manifest.versionCode) throw IOException("安装包版本与更新信息不符")
        val installed = signers(installedInfo(context, SIGNER_FLAGS))
        val incoming = signers(archive)
        if (incoming.isEmpty() || incoming != installed) throw IOException("安装包签名与当前应用不一致，无法覆盖安装")
        if (candidate.manifest.signerSha256.isNotBlank() && candidate.manifest.signerSha256 !in incoming) throw IOException("安装包签名与更新信息不符")
    }

    @Suppress("DEPRECATION")
    private val SIGNER_FLAGS = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

    /** SHA-256 of the current signing certificate(s); the last entry of a rotation history is the current one. */
    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        fun hex(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        if (Build.VERSION.SDK_INT < 28) return info.signatures?.map { hex(it.toByteArray()) }?.toSet().orEmpty()
        val s = info.signingInfo ?: return emptySet()
        return if (s.hasMultipleSigners()) s.apkContentsSigners.map { hex(it.toByteArray()) }.toSet()
        else setOfNotNull(s.signingCertificateHistory?.lastOrNull()?.let { hex(it.toByteArray()) })
    }

    @Suppress("DEPRECATION")
    private fun installedInfo(context: Context, flags: Int): PackageInfo =
        if (Build.VERSION.SDK_INT >= 33) context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        else context.packageManager.getPackageInfo(context.packageName, flags)

    // ---- install --------------------------------------------------------------------------

    /** True when the system lets this app install packages; otherwise [openInstallPermission] first. */
    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(context: Context) {
        context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Commits the verified APK. Call from the foreground: the system may ask the user to confirm. */
    suspend fun install(context: Context) {
        val ready = state.value as? UpdateState.Ready ?: return
        val file = apkFile(context, ready.candidate)
        if (file.length() != ready.candidate.manifest.size) { _state.value = UpdateState.Available(ready.candidate); return }
        _state.value = UpdateState.Installing(ready.candidate)
        try {
            withContext(Dispatchers.IO) {
                val installer = context.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(context.packageName)
                    setSize(file.length())
                    // Once this app is the installer of record, Android 12+ may update without a prompt.
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    session.openWrite("base.apk", 0, file.length()).use { out -> file.inputStream().use { it.copyTo(out) }; session.fsync(out) }
                    val intent = Intent(context, UpdateInstallReceiver::class.java).setAction(ACTION_INSTALL_STATUS)
                    val pending = PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                    session.commit(pending.intentSender)
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { _state.value = UpdateState.Failed("安装失败：${e.message ?: "未知错误"}", ready.candidate) }
    }

    internal fun onInstallStatus(context: Context, intent: Intent) {
        val candidate = (state.value as? UpdateState.Installing)?.candidate
            ?: prefs(context).getString("candidate", null)?.let(UpdateCandidate::fromJson)
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else intent.getParcelableExtra(Intent.EXTRA_INTENT))
                if (confirm != null) context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // The process is replaced; restore() cleans up on next start.
            else -> {
                val reason = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                val message = when (status) {
                    PackageInstaller.STATUS_FAILURE_ABORTED -> "已取消安装"
                    PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "安装包与当前应用冲突，无法覆盖安装"
                    PackageInstaller.STATUS_FAILURE_STORAGE -> "存储空间不足，无法安装"
                    else -> "安装失败" + if (reason.isNotBlank()) "：$reason" else ""
                }
                _state.value = if (candidate != null && apkFile(context, candidate).length() == candidate.manifest.size) {
                    if (status == PackageInstaller.STATUS_FAILURE_ABORTED) UpdateState.Ready(candidate) else UpdateState.Failed(message, candidate)
                } else UpdateState.Failed(message, candidate)
            }
        }
    }
}

/** Receives [PackageInstaller] session results; launches the system confirmation when needed. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = AppUpdater.onInstallStatus(context, intent)
}
