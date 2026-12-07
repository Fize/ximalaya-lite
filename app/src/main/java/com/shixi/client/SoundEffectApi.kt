package com.shixi.client

import android.content.Context
import android.os.Build
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Reads the effect list the server allows for a track. Entitlement stays server-side:
 * we only render what `isNeedVip`/`isAuthorized` permit, we never grant it ourselves.
 */
class SoundEffectApi(private val context: Context) {
    data class Entry(val id: Int, val name: String, val needVip: Boolean, val authorized: Boolean)

    private val http = OkHttpClient.Builder().retryOnConnectionFailure(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()

    /** Returns the server's list, or null when the endpoint gives no usable payload. */
    fun list(trackId: Long, albumId: Long): List<Entry>? {
        val url = "https://mobile.ximalaya.com/mobile-playpage/playpage/track/qualityAndEffect/$trackId/" +
            "ts-${System.currentTimeMillis()}?albumId=$albumId&device=android"
        val request = Request.Builder().url(url)
            .header("user-agent", "ting_9.4.74.3(Android)")
            .header("Accept", "*/*")
            .header("Cookie2", "\$version=1")
            .header("Cookie", cookie())
            .get().build()
        val body = try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                response.body?.string() ?: return null
            }
        } catch (_: IOException) {
            return null
        }
        val info = runCatching { JSONObject(body).getJSONObject("data").optString("soundEffectInfo") }.getOrNull()
        if (info.isNullOrEmpty()) return null
        val array = runCatching { JSONObject(info).optJSONArray("soundEffects") }.getOrNull() ?: return null
        val result = ArrayList<Entry>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optInt("id", -1)
            if (id <= 0) continue
            result += Entry(
                id = id,
                name = item.optString("name"),
                needVip = item.optBoolean("isNeedVip", false),
                authorized = item.optBoolean("isAuthorized", false),
            )
        }
        return result
    }

    /**
     * Device identity is only sent alongside a token. A `_device` cookie without `_token`
     * makes the server treat the caller as a logged-out account and marks every effect
     * `isNeedVip`, which would grey out effects that are actually free.
     */
    private fun cookie(): String {
        val session = AccountManager.get(context).lease()?.session
        val signedIn = session != null && session.uid > 0 && session.token.isNotBlank()
        return buildString {
            if (signedIn) append("1&_device=android&").append(AccountContentApi.deviceId(context)).append("&9.4.74.3;")
            append("channel=shixi;impl=").append(context.packageName).append(";osversion=").append(Build.VERSION.SDK_INT).append(';')
            if (signedIn) append("1&_token=").append(session!!.uid).append('&').append(session.token).append(';')
        }
    }
}
