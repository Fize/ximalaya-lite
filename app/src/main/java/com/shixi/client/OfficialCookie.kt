package com.shixi.client

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.telephony.TelephonyManager
import android.util.DisplayMetrics
import android.view.WindowManager
import com.ximalaya.ting.android.xmutil.BaseDeviceUtil
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The official 9.4.74.3 client's request identity, rebuilt field by field from
 * `CommonRequestM.getCommonCookie(-1)`, `getCoreCookie`, `getCommonCookies` and `getUserAgent`.
 *
 * Values that only a bundled third-party SDK can produce (Xuid, Umeng `umid`, MSA `ao`/`oaid`,
 * config-center `fp`, location `NSUP`) are left out exactly the way the official code leaves them
 * out when that SDK returns nothing.
 */
internal object OfficialClient {
    const val PACKAGE = "com.ximalaya.ting.android"
    /** getVersionName() keeps only the first three parts of "9.4.74.3". */
    const val VERSION = "9.4.74"
    /** Walle channel (APK signing block 0x71777777) of the reference 9.4.74.3 package. */
    const val CHANNEL = "seo-web-1"
    /** host.util.e.c.n: request environment, 1 = production. */
    private const val ENVIRONMENT = 1
    /** CommonRequestM.MAX_COOKIE_SIZE for non-ad requests. */
    private const val MAX_COOKIE_SIZE = 1228

    private fun utf8(value: String) = URLEncoder.encode(value, "UTF-8")

    fun userAgent(): String = "ting_$VERSION(${utf8(Build.MODEL)},Android${Build.VERSION.SDK_INT})"

    /**
     * libencrypt.so ends the process when it is re-entered after a pause, so it only ever runs in
     * the `:historySigner` process (see [DeviceIdentityReader]); the values are cached per process.
     * Both are in the official code's omit-when-empty group except XD, whose key is always written.
     */
    @Volatile private var cachedIdentity: DeviceIdentity? = null
    private fun identity(context: Context): DeviceIdentity =
        cachedIdentity ?: synchronized(this) {
            cachedIdentity ?: (DeviceIdentityReader.read(context) ?: DeviceIdentity("", "")).also { cachedIdentity = it }
        }

    /** getCommonCookie(-1, null) for a logged-in request; resource type -1 adds no type-specific fields. */
    fun cookie(context: Context, uid: Long, token: String): String {
        val app = context.applicationContext
        val device = identity(app)
        val core = buildString {
            append(ENVIRONMENT).append("&_device=android&")
            device.token.takeIf { it.isNotEmpty() }?.let { append(it).append('&') }
            append(VERSION).append(';')
            append(ENVIRONMENT).append("&_token=").append(uid).append('&').append(token).append(';')
            append("channel=").append(CHANNEL).append(';')
            append("impl=").append(PACKAGE).append(';')
            append("osversion=").append(Build.VERSION.SDK_INT).append(';')
        }
        val common = commonCookies(app, device.xd)
        // Config center has not overridden url_cookie_verify_mode: ds.f45189c keeps its default 1.
        val extra = "url_verify_mode=1;"
        return buildString {
            append(core)
            when {
                core.length + common.length + extra.length <= MAX_COOKIE_SIZE -> append(common).append(extra)
                core.length + common.length <= MAX_COOKIE_SIZE -> append(common)
            }
            append("domain=.ximalaya.com;").append("path=/;")
        }
    }

    private fun commonCookies(context: Context, xd: String): String {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val telephony = context.getSystemService(TelephonyManager::class.java)
        val network = networkType(context, connectivity, telephony)
        return buildString {
            append("device_model=").append(utf8(Build.MODEL)).append(';')
            xum(context, network == NetworkKind.WIFI)?.let { append("XUM=").append(it).append(';') }
            // XIM: framework.util.y.b, IMEI; "" from Android 10 and without READ_PHONE_STATE before that.
            append("XIM=").append(';')
            append("c-oper=").append(operatorName(operator(telephony))).append(';')
            if (network != NetworkKind.INVALID) append("net-mode=").append(network.label.uppercase(Locale.US)).append(';')
            // No China Unicom King Card service: freeflow.a.a(...) is false and f104153c is false.
            append("freeFlowType=0;")
            append("res=").append(utf8(screen(context))).append(';')
            // NSUP: last known location; no location permission, so empty and omitted.
            append("AID=").append(base64(androidId(context))).append(';')
            Build.MANUFACTURER.takeIf { it.isNotEmpty() }?.let { append("manufacturer=").append(utf8(it)).append(';') }
            append("XD=").append(xd.replace("\n", "")).append(';')
            // umid: Umeng UMID, no Umeng SDK, omitted.
            append("xm_grade=").append(deviceGrade(context)).append(';')
            // Minors mode and special (elder / accessibility) mode are off.
            append("minorProtectionStatus=0;")
            append("specialModeStatus=0;")
            // ao / oaid / newChannelId / play-mode / pcdnFree / hmVOver3 are empty or off here.
        }
    }

    /** CommonRequestM.getAndroidId: BaseDeviceUtil.getAndroidId ("undefined" for missing or known-bad ids). */
    private fun androidId(context: Context): String = BaseDeviceUtil.getAndroidId(context) ?: "undefined"

    @Volatile private var cachedXum: String? = null
    /** DeviceUtil.a(context, isWifi): base64 of the wlan0 MAC bytes; nothing from Android 10 or off Wi-Fi. */
    private fun xum(context: Context, wifi: Boolean): String? {
        cachedXum?.let { return it }
        val mac = BaseDeviceUtil.getLocalMacAddress(context, wifi)
        if (mac.isNullOrEmpty()) return null
        val hex = mac.replace(":", "")
        val bytes = ByteArray(hex.length / 2) { i -> ((Character.digit(hex[2 * i], 16) shl 4) or Character.digit(hex[2 * i + 1], 16)).toByte() }
        return android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP).also { cachedXum = it }
    }

    /** opensdk.httputil.util.a.a: standard alphabet, '=' padded. */
    internal fun base64(value: String): String =
        android.util.Base64.encodeToString(value.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)

    /** NetworkType.getOperatorInner + getMobileOperatorName. */
    internal fun operator(telephony: TelephonyManager?): Int {
        val sim = runCatching { telephony?.simOperator }.getOrNull()
        if (telephony == null || sim.isNullOrEmpty()) return 3
        return when (sim) {
            "46000", "46002", "46007", "46020" -> 0
            "46001", "46006", "46009" -> 1
            "46003", "46005", "46011" -> 2
            else -> 3
        }
    }
    internal fun operatorName(operator: Int): String = utf8(when (operator) { 0 -> "中国移动"; 1 -> "中国联通"; 2 -> "中国电信"; else -> "未知" })

    internal enum class NetworkKind(val label: String) { INVALID("no_network"), WAP("wap"), G2("2g"), G3("3g"), G4("4g"), WIFI("wifi"), G5("5g") }

    /**
     * xmutil.NetworkType.getNetWorkTypeInner / getMobileNetworkMode. getNetworkType needs
     * READ_PHONE_STATE on newer releases and we do not hold it, so a SecurityException leaves the
     * subtype unknown and the official default branch (WAP) applies, as it does for any unknown type.
     */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun networkType(context: Context, connectivity: ConnectivityManager?, telephony: TelephonyManager?): NetworkKind {
        val info = runCatching { connectivity?.activeNetworkInfo }.getOrNull()
        if (info == null || !info.isConnected) return NetworkKind.INVALID
        return when {
            info.typeName.equals("WIFI", true) -> NetworkKind.WIFI
            info.typeName.equals("MOBILE", true) -> mobileKind(runCatching { telephony?.networkType ?: -1 }.getOrDefault(-1))
            else -> NetworkKind.INVALID
        }
    }
    internal fun mobileKind(type: Int): NetworkKind = when (type) {
        20 -> NetworkKind.G5
        1, 2, 4, 7, 11 -> NetworkKind.G2
        3, 5, 6, 8, 9, 10, 12, 14, 15 -> NetworkKind.G3
        13 -> NetworkKind.G4
        else -> NetworkKind.WAP
    }

    /** framework.util.c.a / c.b: default display size, "width,height". */
    @Suppress("DEPRECATION")
    private fun screen(context: Context): String {
        val display = context.getSystemService(WindowManager::class.java)?.defaultDisplay ?: return "1,1"
        val point = android.graphics.Point().also { display.getSize(it) }
        return "${point.x},${point.y}"
    }

    @Volatile private var cachedGrade: Int? = null

    /** detect.PhoneGrade.e(): 0 real device, 1 missing hardware traits, 2 emulator. */
    internal fun deviceGrade(context: Context): Int = cachedGrade ?: run {
        val grade = when {
            emulatorBuild() -> 2
            operatorNamedAndroid(context) -> 2
            missingTraits(context) -> 1
            else -> 0
        }
        cachedGrade = grade
        grade
    }
    private fun emulatorBuild(): Boolean =
        Build.FINGERPRINT.lowercase().contains("vbox") || Build.FINGERPRINT.equals("sdk", true) ||
            Build.MODEL.contains("google_sdk") || Build.MODEL.contains("Emulator") ||
            Build.MANUFACTURER.contains("Genymotion") || Build.PRODUCT.contains("google_sdk") ||
            Build.HARDWARE.equals("goldfish", true) || Build.BRAND.equals("generic", true)
    private fun operatorNamedAndroid(context: Context): Boolean =
        runCatching { "android".equals(context.getSystemService(TelephonyManager::class.java).networkOperatorName, true) }.getOrDefault(false)
    @Suppress("DEPRECATION")
    private fun missingTraits(context: Context): Boolean {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if ((battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1) <= 0) return true
        if ((battery?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1) <= 0) return true
        if (tablet(context)) return false
        val gps = runCatching { context.getSystemService(LocationManager::class.java)?.allProviders?.contains("gps") == true }.getOrDefault(false)
        if (!gps) return true
        val sensors = context.getSystemService(SensorManager::class.java)?.getSensorList(Sensor.TYPE_ALL).orEmpty()
        if (sensors.none { it.type == Sensor.TYPE_GRAVITY || it.type == Sensor.TYPE_ACCELEROMETER || it.type == Sensor.TYPE_LIGHT }) return true
        if (BluetoothAdapter.getDefaultAdapter() == null) return true
        val dial = runCatching {
            Intent(Intent.ACTION_DIAL, Uri.parse("tel:123456")).resolveActivity(context.packageManager) != null
        }.getOrDefault(true)
        return !dial
    }
    /** detect.c.a: diagonal over 7 inches counts as a tablet. */
    @Suppress("DEPRECATION")
    private fun tablet(context: Context): Boolean {
        val metrics = DisplayMetrics()
        context.getSystemService(WindowManager::class.java)?.defaultDisplay?.getMetrics(metrics) ?: return false
        val inches = sqrt((metrics.widthPixels / metrics.xdpi).toDouble().pow(2) + (metrics.heightPixels / metrics.ydpi).toDouble().pow(2))
        return inches != 0.0 && inches > 7.0
    }
}
