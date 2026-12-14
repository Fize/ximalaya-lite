package com.shixi.client

import android.content.Context
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A validated challenge, never a general purpose authenticated URL. */
internal class WebLoginCode private constructor(private val id: String, private val target: String) {
    /** Name of the client asking to sign in, as shown on the confirmation screen. */
    val client: String get() = names[target] ?: target

    fun url(): HttpUrl = checkNotNull("https://mobile.ximalaya.com/passport-sign-mobile/qrcode/login/$id/qrcode-7172636f6465".toHttpUrlOrNull())
        .newBuilder().addQueryParameter("to", target).build()

    companion object {
        private val path = Regex("/passport-sign-mobile/qrcode/login/([A-Fa-f0-9]{32})/qrcode-7172636f6465")
        /** Friendlier names for known clients; any other client is shown by its own `to` label. */
        private val names = mapOf("喜马拉雅WEB" to "喜马拉雅网页版")
        /**
         * `to` only labels the client requesting sign-in (web, desktop app, ...); host, path and challenge id
         * decide where the token goes. It is shown verbatim, so keep it short and free of control, bidi or markup.
         */
        private fun label(value: String?): Boolean = value != null && value.isNotBlank() && value == value.trim() &&
            value.codePointCount(0, value.length) <= 24 && value.all { it.isLetterOrDigit() || it in " -_.·()（）" }
        fun parse(raw: String): WebLoginCode? {
            if (raw.length !in 1..2048 || raw.any { it.isWhitespace() || it == '\\' || it.code < 32 }) return null
            val url = raw.toHttpUrlOrNull() ?: return null
            val target = url.queryParameter("to")
            if (url.scheme != "https" || url.host != "mobile.ximalaya.com" || url.port != 443 ||
                url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null ||
                url.querySize != 1 || url.queryParameterNames != setOf("to") || !label(target)) return null
            val match = path.matchEntire(url.encodedPath) ?: return null
            return WebLoginCode(match.groupValues[1], target!!)
        }
    }
}

internal class WebLoginFailure(val notice: String) : IOException()

internal class WebLoginApi(context: Context, private val account: AccountManager, client: OkHttpClient = OkHttpClient()) {
    private val app = context.applicationContext
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS).build()

    fun call(code: WebLoginCode, lease: AccountLease, permitted: () -> Boolean): Call {
        val url = code.url()
        check(WebLoginCode.parse(url.toString()) != null)
        val request = Request.Builder().url(url)
            .post(object : RequestBody() {
                override fun contentType() = "application/json; charset=utf-8".toMediaType()
                override fun contentLength() = 4L
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) { sink.writeUtf8("null") }
            }).build()
        // Recheck just before dispatch; leaving the screen or changing accounts revokes the permit.
        // The identity is also taken here: it needs an IPC round trip and must not block the UI.
        val guarded = http.newBuilder().apply {
            interceptors().add(0) { chain ->
                if (!account.current(lease) || !permitted()) throw WebLoginFailure("登录状态已变化，请重新扫描")
                // CommonRequestM.addHeader(builder, null, url) order: Cookie, Cookie2, Accept, user-agent.
                chain.proceed(chain.request().newBuilder()
                    .header("Cookie", OfficialClient.cookie(app, lease.session.uid, lease.session.token))
                    .header("Cookie2", "\$version=1").header("Accept", "*/*")
                    .header("user-agent", OfficialClient.userAgent()).build())
            }
        }.build()
        return guarded.newCall(request)
    }

    /**
     * LoginRequest's runner: ret 0 is success. 20000/20004/20005/20012/33009 are routed to the login
     * screen's handler, which the scanner page never registers, so like every other ret the official
     * app just shows the server's msg. The handler's meaning is kept here as a hint.
     */
    fun accept(response: Response) {
        response.use {
            if (it.code == 401 || it.code == 403) throw WebLoginFailure("登录状态未通过验证，请更新登录状态后重新扫描（HTTP ${it.code}）")
            if (!it.isSuccessful) throw WebLoginFailure("未能确认登录，请刷新电脑上的二维码后重新扫描（HTTP ${it.code}）")
            val source = it.body.source()
            if (source.request(65_537)) throw WebLoginFailure("未能确认登录，请刷新电脑上的二维码后重新扫描（响应过大）")
            val text = source.readUtf8()
            val data = try { JSONObject(text) } catch (_: Exception) { throw WebLoginFailure("未能确认登录，请刷新电脑上的二维码后重新扫描（响应格式异常）") }
            val result = data.opt("ret")
            val ret = if (result is Int || result is Long) (result as Number).toLong() else null
            if (ret == 0L) return
            val detail = serverDetail(result, data.optString("msg"))
            throw WebLoginFailure(when (ret) {
                50L -> "登录状态未通过验证，请更新登录状态后重新扫描"
                20000L -> "账号已被冻结，无法确认登录"
                20004L, 20005L, 20012L -> "账号需要先完成身份验证，请在喜马拉雅官方 App 中登录验证后重新扫描"
                33009L -> "账号的手机号绑定需要确认，请在喜马拉雅官方 App 中处理后重新扫描"
                else -> "二维码未获授权或已失效，请刷新电脑上的二维码后重新扫描"
            } + detail)
        }
    }

    /** Server's own ret/msg for diagnosis; msg is untrusted, so only short plain text is shown. */
    private fun serverDetail(ret: Any?, msg: String): String {
        val code = when (ret) { is Int, is Long -> ret.toString(); null -> "无"; else -> "非数字" }
        val text = msg.filter { c -> c.isLetterOrDigit() || c in " ，。,.:：!！?？-_()（）" }.trim().take(40)
        return if (text.isEmpty()) "（ret=$code）" else "（ret=$code：$text）"
    }
}
