package com.shixi.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatePolicyTest {
    private val sha = "a".repeat(64)

    private fun release(tag: String, pre: Boolean, apk: String = "ximalaya-lite-$tag.apk", draft: Boolean = false, manifest: Boolean = true) =
        ReleaseInfo(tag, tag, "notes", pre, draft, "https://github.com/x/$tag",
            buildMap {
                put(apk, "https://github.com/x/$apk")
                put(UpdatePolicy.SUMS_ASSET, "https://github.com/x/$tag/SHA256SUMS")
                if (manifest) put(UpdatePolicy.MANIFEST_ASSET, "https://github.com/x/$tag/update.json")
            })

    private fun manifest(r: ReleaseInfo, code: Long, minSdk: Int = 26, channel: UpdateChannel = if (r.prerelease) UpdateChannel.BETA else UpdateChannel.STABLE) =
        UpdateManifest(code, r.tag.removePrefix("v"), channel, "ximalaya-lite-${r.tag}.apk", 1000, sha, "b".repeat(64), minSdk)

    @Test fun stableChannelIgnoresPreReleases() {
        val beta = release("v0.3.3-beta", true); val stable = release("v0.3.2", false)
        val found = listOf(beta to manifest(beta, 17), stable to manifest(stable, 16))
        assertEquals(UpdateDecision.UpToDate, UpdatePolicy.decide(found, UpdateChannel.STABLE, 16, 34))
        val offer = UpdatePolicy.decide(found, UpdateChannel.BETA, 16, 34) as UpdateDecision.Offer
        assertEquals(17, offer.candidate.manifest.versionCode)
    }

    @Test fun betaChannelTakesANewerStable() {
        val beta = release("v0.3.3-beta", true); val stable = release("v0.3.3", false)
        val found = listOf(stable to manifest(stable, 18), beta to manifest(beta, 17))
        val offer = UpdatePolicy.decide(found, UpdateChannel.BETA, 16, 34) as UpdateDecision.Offer
        assertEquals("v0.3.3", offer.candidate.release.tag)
    }

    @Test fun versionCodeDecidesEvenWhenNamesGoBackwards() {
        // 0.3.6-beta (code 12) shipped before 0.3.0 (code 13).
        val old = release("v0.3.6-beta", true); val newer = release("v0.3.0", false)
        val found = listOf(newer to manifest(newer, 13), old to manifest(old, 12))
        val offer = UpdatePolicy.decide(found, UpdateChannel.BETA, 11, 34) as UpdateDecision.Offer
        assertEquals(13, offer.candidate.manifest.versionCode)
    }

    @Test fun neverDowngradesAfterSwitchingToStable() {
        val stable = release("v0.3.2", false)
        assertEquals(UpdateDecision.AheadOfChannel, UpdatePolicy.decide(listOf(stable to manifest(stable, 16)), UpdateChannel.STABLE, 17, 34))
    }

    @Test fun rejectsInconsistentChannelMissingApkTooHighSdkAndIgnored() {
        val pre = release("v0.4.0-beta", true)
        assertEquals(UpdateDecision.UpToDate, UpdatePolicy.decide(listOf(pre to manifest(pre, 20, channel = UpdateChannel.STABLE)), UpdateChannel.BETA, 16, 34))
        val noApk = release("v0.4.0", false, apk = "other.apk")
        assertEquals(UpdateDecision.UpToDate, UpdatePolicy.decide(listOf(noApk to manifest(noApk, 20)), UpdateChannel.STABLE, 16, 34))
        val future = release("v0.4.1", false)
        assertEquals(UpdateDecision.UpToDate, UpdatePolicy.decide(listOf(future to manifest(future, 21, minSdk = 40)), UpdateChannel.STABLE, 16, 34))
        assertEquals(UpdateDecision.UpToDate, UpdatePolicy.decide(listOf(future to manifest(future, 21)), UpdateChannel.STABLE, 16, 34, ignoredCode = 21))
    }

    @Test fun eligibleSkipsDraftsAndReleasesWithoutManifest() {
        val list = listOf(release("d", false, draft = true), release("old", false, manifest = false), release("b", true), release("s", false))
        assertEquals(listOf("s"), UpdatePolicy.eligible(list, UpdateChannel.STABLE).map { it.tag })
        assertEquals(listOf("b", "s"), UpdatePolicy.eligible(list, UpdateChannel.BETA).map { it.tag })
    }

    @Test fun parsesGithubReleasesAndManifest() {
        val json = """[{"tag_name":"v0.3.3-beta","name":"0.3.3-beta","body":"修复","prerelease":true,"draft":false,"html_url":"https://github.com/x",
            "assets":[{"name":"update.json","browser_download_url":"https://github.com/u.json"},{"name":"bad","browser_download_url":"http://insecure"}]}]"""
        val r = UpdatePolicy.parseReleases(json).single()
        assertTrue(r.prerelease); assertEquals(setOf("update.json"), r.assets.keys)
        assertEquals(setOf("update.json", "bad"), UpdatePolicy.parseReleases(json, allowHttp = true).single().assets.keys)
        val m = UpdatePolicy.parseManifest("""{"schema":1,"versionCode":17,"versionName":"0.3.3-beta","channel":"beta","apk":"a.apk","size":5,"sha256":"${sha.uppercase()}","signerSha256":"AB:CD","minSdk":26}""")!!
        assertEquals(17, m.versionCode); assertEquals(sha, m.sha256); assertEquals("abcd", m.signerSha256)
        assertNull(UpdatePolicy.parseManifest("""{"schema":2,"versionCode":17}"""))
        assertNull(UpdatePolicy.parseManifest("""{"schema":1,"versionCode":17,"versionName":"x","channel":"beta","apk":"../a.apk","size":5,"sha256":"$sha"}"""))
    }

    @Test fun candidateSurvivesPersistence() {
        val r = release("v0.3.3", false); val c = UpdateCandidate(r, manifest(r, 18))
        assertEquals(c.copy(release = c.release.copy(draft = false)), UpdateCandidate.fromJson(c.toJson()))
    }

    @Test fun readsSha256Sums() {
        val sums = "${"c".repeat(64)}  ximalaya-lite-0.3.2.apk\n${"d".repeat(64)} *update.json\n"
        assertEquals("c".repeat(64), UpdatePolicy.sumFor(sums, "ximalaya-lite-0.3.2.apk"))
        assertEquals("d".repeat(64), UpdatePolicy.sumFor(sums, "update.json"))
        assertNull(UpdatePolicy.sumFor(sums, "missing.apk"))
    }

    @Test fun channelDefaultsFollowTheRunningBuild() {
        assertEquals(UpdateChannel.BETA, UpdateChannel.defaultFor("0.3.3-beta"))
        assertEquals(UpdateChannel.STABLE, UpdateChannel.defaultFor("0.3.2"))
    }
}
