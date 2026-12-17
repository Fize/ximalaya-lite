package com.shixi.client

import org.json.JSONArray
import org.json.JSONObject

/** Update channel. Beta also receives stable releases; stable never receives pre-releases. */
enum class UpdateChannel(val key: String, val label: String) {
    STABLE("stable", "正式版"), BETA("beta", "测试版");
    companion object {
        fun of(key: String?): UpdateChannel? = entries.firstOrNull { it.key == key }
        /**
         * A fresh install follows the channel of the build that is running. Betas and release
         * candidates (`-beta`, `-rc`) are pre-releases; must match release.yml's channel rule.
         */
        fun defaultFor(versionName: String): UpdateChannel =
            if (PRE_RELEASE.containsMatchIn(versionName)) BETA else STABLE

        private val PRE_RELEASE = Regex("-(beta|rc)", RegexOption.IGNORE_CASE)
    }
}

/** One GitHub Release, reduced to what the updater reads. */
data class ReleaseInfo(val tag: String, val name: String, val body: String, val prerelease: Boolean, val draft: Boolean,
    val htmlUrl: String, val assets: Map<String, String>)

/** `update.json`, published next to every release APK. Only `versionCode` decides order. */
data class UpdateManifest(val versionCode: Long, val versionName: String, val channel: UpdateChannel, val apk: String,
    val size: Long, val sha256: String, val signerSha256: String, val minSdk: Int)

/** A release the device may move to, with everything needed to download and verify it. */
data class UpdateCandidate(val release: ReleaseInfo, val manifest: UpdateManifest) {
    val apkUrl: String get() = release.assets.getValue(manifest.apk)
    val sumsUrl: String? get() = release.assets[UpdatePolicy.SUMS_ASSET]

    fun toJson(): String = JSONObject()
        .put("release", JSONObject().put("tag", release.tag).put("name", release.name).put("body", release.body)
            .put("prerelease", release.prerelease).put("htmlUrl", release.htmlUrl)
            .put("assets", JSONObject().apply { release.assets.forEach { (k, v) -> put(k, v) } }))
        .put("manifest", UpdatePolicy.manifestJson(manifest)).toString()

    companion object {
        fun fromJson(text: String): UpdateCandidate? = runCatching {
            val root = JSONObject(text)
            val r = root.getJSONObject("release")
            val assets = r.getJSONObject("assets").let { a -> a.keys().asSequence().associateWith { a.getString(it) } }
            val release = ReleaseInfo(r.getString("tag"), r.optString("name"), r.optString("body"), r.getBoolean("prerelease"), false, r.optString("htmlUrl"), assets)
            UpdateCandidate(release, UpdatePolicy.parseManifest(root.getJSONObject("manifest").toString()) ?: return null)
        }.getOrNull()
    }
}

/** Why no update is offered, when the reason is worth showing. */
sealed interface UpdateDecision {
    data class Offer(val candidate: UpdateCandidate) : UpdateDecision
    /** Current build is newer than anything in its channel (e.g. a beta after switching to stable). */
    data object AheadOfChannel : UpdateDecision
    data object UpToDate : UpdateDecision
}

object UpdatePolicy {
    const val MANIFEST_ASSET = "update.json"
    const val SUMS_ASSET = "SHA256SUMS"
    /** At most this many eligible releases get their manifest fetched per check. */
    const val MANIFEST_LOOKUPS = 3
    private val SHA256 = Regex("^[0-9a-f]{64}$")

    /** [allowHttp] exists only for debug builds pointed at a local test server; releases always use https. */
    fun parseReleases(text: String, allowHttp: Boolean = false): List<ReleaseInfo> {
        val array = JSONArray(text)
        return (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val assets = o.optJSONArray("assets") ?: JSONArray()
            ReleaseInfo(o.optString("tag_name"), o.optString("name"), o.optString("body"), o.optBoolean("prerelease"), o.optBoolean("draft"),
                o.optString("html_url"),
                (0 until assets.length()).mapNotNull { j -> assets.optJSONObject(j) }
                    .filter { it.optString("name").isNotBlank() && it.optString("browser_download_url").let { url -> url.startsWith("https://") || allowHttp && url.startsWith("http://") } }
                    .associate { it.getString("name") to it.getString("browser_download_url") })
        }
    }

    /** Returns null for anything malformed; a release without a valid manifest is never offered. */
    fun parseManifest(text: String): UpdateManifest? = runCatching {
        val o = JSONObject(text)
        if (o.optInt("schema", 0) != 1) return null
        val manifest = UpdateManifest(o.getLong("versionCode"), o.getString("versionName"), UpdateChannel.of(o.getString("channel")) ?: return null,
            o.getString("apk"), o.getLong("size"), o.getString("sha256").lowercase(), o.optString("signerSha256").lowercase().replace(":", ""),
            o.optInt("minSdk", 1))
        manifest.takeIf { it.versionCode > 0 && it.size > 0 && SHA256.matches(it.sha256) && it.apk.endsWith(".apk") && !it.apk.contains('/') }
    }.getOrNull()

    fun manifestJson(m: UpdateManifest): JSONObject = JSONObject().put("schema", 1).put("versionCode", m.versionCode).put("versionName", m.versionName)
        .put("channel", m.channel.key).put("apk", m.apk).put("size", m.size).put("sha256", m.sha256).put("signerSha256", m.signerSha256).put("minSdk", m.minSdk)

    /** Releases whose manifest is worth fetching, newest first as GitHub lists them. */
    fun eligible(releases: List<ReleaseInfo>, channel: UpdateChannel): List<ReleaseInfo> = releases
        .filter { !it.draft && (channel == UpdateChannel.BETA || !it.prerelease) && MANIFEST_ASSET in it.assets }
        .take(MANIFEST_LOOKUPS)

    /**
     * Picks the highest `versionCode` above the running one. Version names are not ordered
     * (0.3.6-beta shipped before 0.3.0), so they are never compared.
     */
    fun decide(found: List<Pair<ReleaseInfo, UpdateManifest>>, channel: UpdateChannel, currentCode: Long, sdk: Int, ignoredCode: Long = 0): UpdateDecision {
        val consistent = found.filter { (release, manifest) ->
            // The manifest's channel must agree with how the release is published.
            (manifest.channel == UpdateChannel.BETA) == release.prerelease &&
                (channel == UpdateChannel.BETA || !release.prerelease) &&
                manifest.apk in release.assets
        }
        val installable = consistent.filter { it.second.minSdk <= sdk }
        val best = installable.filter { it.second.versionCode > currentCode && it.second.versionCode != ignoredCode }.maxByOrNull { it.second.versionCode }
        return when {
            best != null -> UpdateDecision.Offer(UpdateCandidate(best.first, best.second))
            channel == UpdateChannel.STABLE && consistent.isNotEmpty() && consistent.all { it.second.versionCode < currentCode } -> UpdateDecision.AheadOfChannel
            else -> UpdateDecision.UpToDate
        }
    }

    /** Feed entries carry no pre-release flag, so the fallback reads a few more manifests. */
    const val FEED_LOOKUPS = 6

    /**
     * Parses `releases.atom`, the fallback when the REST API is rate limited (it does not count
     * against the 60 requests/hour quota). Asset URLs follow `<downloadBase>/<tag>/<file>`; the
     * pre-release flag is unknown here and is taken from each manifest's channel instead.
     */
    fun parseFeed(xml: String, downloadBase: String): List<ReleaseInfo> =
        Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL).findAll(xml).mapNotNull { m ->
            val entry = m.groupValues[1]
            val link = Regex("<link[^>]*href=\"([^\"]+)\"").find(entry)?.groupValues?.get(1) ?: return@mapNotNull null
            val tag = java.net.URLDecoder.decode(link.substringAfter("/releases/tag/", ""), "UTF-8").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL).find(entry)?.groupValues?.get(1)?.let(::unescape).orEmpty()
            val content = Regex("<content[^>]*>(.*?)</content>", RegexOption.DOT_MATCHES_ALL).find(entry)?.groupValues?.get(1).orEmpty()
            val base = "${downloadBase.trimEnd('/')}/${java.net.URLEncoder.encode(tag, "UTF-8")}"
            ReleaseInfo(tag, title, htmlToText(unescape(content)), false, false, link,
                mapOf(MANIFEST_ASSET to "$base/$MANIFEST_ASSET", SUMS_ASSET to "$base/$SUMS_ASSET"))
        }.toList()

    /** Completes a feed release once its manifest is known: channel decides pre-release, and the APK URL is derived. */
    fun completeFeedRelease(release: ReleaseInfo, manifest: UpdateManifest): ReleaseInfo = release.copy(
        prerelease = manifest.channel == UpdateChannel.BETA,
        assets = release.assets + (manifest.apk to release.assets.getValue(MANIFEST_ASSET).substringBeforeLast('/') + "/" + manifest.apk))

    private fun unescape(text: String): String = text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&apos;", "'").replace("&amp;", "&")

    /** Release notes as plain lines: headings and paragraphs on their own line, list items as "- ". */
    internal fun htmlToText(html: String): String = html
        .replace(Regex("(?i)<li[^>]*>"), "- ")
        .replace(Regex("(?i)<br\\s*/?>|</(p|li|h[1-6]|ul|ol|div)>"), "\n")
        .replace(Regex("<[^>]+>"), "")
        .let(::unescape)
        .lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

    /** Reads the digest for [apk] from a `sha256sum` listing. */
    fun sumFor(sums: String, apk: String): String? = sums.lineSequence()
        .map { it.trim().split(Regex("\\s+"), limit = 2) }
        .firstOrNull { it.size == 2 && it[1].removePrefix("*") == apk }?.get(0)?.lowercase()
}
