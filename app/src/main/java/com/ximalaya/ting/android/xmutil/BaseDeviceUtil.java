package com.ximalaya.ting.android.xmutil;

import android.content.Context;
import android.os.Build;
import android.os.Process;
import android.provider.Settings;
import android.telephony.TelephonyManager;
import android.text.TextUtils;
import java.util.UUID;

/**
 * Official 9.4.74.3 xmutil.BaseDeviceUtil methods that libencrypt.so calls back by exact name
 * (JNI GetStaticMethodID). Only what the native library actually resolves lives here.
 */
public final class BaseDeviceUtil {
    private BaseDeviceUtil() {}

    /** Called by EncryptUtil.pmTQGJMvJa (DeviceTokenUtil.getOldDeviceToken). Same logic as the official method. */
    @SuppressWarnings({"deprecation", "HardwareIds", "MissingPermission"})
    public static synchronized String generateUUID(Context context) {
        if (isEmulator()) return UUID.randomUUID().toString();
        UUID uuid = null;
        if (context != null) {
            try {
                String id = Settings.Secure.getString(context.getContentResolver(), "android_id");
                if (!TextUtils.isEmpty(id) && !"9774d56d682e549c".equals(id) && !"a5f5faddde9e9f02".equals(id)
                        && !"8e17f7422b35fbea".equals(id) && !"780e2c5023c135b5".equals(id)) {
                    uuid = UUID.nameUUIDFromBytes(id.getBytes("UTF-8"));
                } else if (context.checkPermission("Manifest.permission.READ_PHONE_STATE", Process.myPid(), Process.myUid()) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    // The official code checks this literal (not a real permission name), so this branch never runs.
                    TelephonyManager telephony = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
                    String deviceId = telephony.getDeviceId();
                    if (!TextUtils.isEmpty(deviceId)) uuid = UUID.nameUUIDFromBytes(deviceId.getBytes("UTF-8"));
                }
            } catch (Exception ignored) {
            }
        }
        if (uuid == null) uuid = UUID.randomUUID();
        return uuid.toString();
    }

    private static String mAndroidId;
    private static int sGetAndroidIdTimes;

    /** Called by EncryptUtil.OORARNmSWI (XD). Official: at most two reads, bad ids become "undefined". */
    public static synchronized String getAndroidId(Context context) {
        if (!TextUtils.isEmpty(mAndroidId) || sGetAndroidIdTimes >= 2) return mAndroidId;
        sGetAndroidIdTimes++;
        if (context != null) {
            try {
                mAndroidId = Settings.Secure.getString(context.getContentResolver(), "android_id");
            } catch (Exception ignored) {
            }
        }
        if (mAndroidId == null || mAndroidId.equalsIgnoreCase("android_id") || mAndroidId.equalsIgnoreCase("9774d56d682e549c")
                || mAndroidId.equalsIgnoreCase("a5f5faddde9e9f02")) {
            mAndroidId = "undefined";
        }
        return mAndroidId;
    }

    private static String mImei;
    private static int sTryGetImeiTimes;

    /** Called by EncryptUtil.OORARNmSWI (XD). Official getIMEIAndNotDefual(context, false); "" on any failure. */
    @SuppressWarnings({"deprecation", "HardwareIds", "MissingPermission"})
    public static synchronized String getIMEI(Context context) {
        try {
            if (context == null || Build.VERSION.SDK_INT >= 29) return "";
            if (mImei != null && !"undefined".equals(mImei)) return mImei;
            if (sTryGetImeiTimes >= 3) return "";
            sTryGetImeiTimes++;
            TelephonyManager telephony = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            mImei = Build.VERSION.SDK_INT >= 26 ? telephony.getImei() : telephony.getDeviceId();
            return mImei;
        } catch (Exception e) {
            return "";
        }
    }

    private static String mCachedMacAddress;
    private static int sTryGetMacAddressTimes;

    /** Official getLocalMacAddress(context): Wi-Fi only from Android 6, nothing from Android 10. */
    public static String getLocalMacAddress(Context context) {
        return getLocalMacAddress(context, connectedToWifi(context));
    }

    /** Official getLocalMacAddress(context, isWifi), also the source of the XUM cookie. */
    public static synchronized String getLocalMacAddress(Context context, boolean wifi) {
        if (Build.VERSION.SDK_INT >= 29) return "";
        if (!TextUtils.isEmpty(mCachedMacAddress)) return mCachedMacAddress;
        if (sTryGetMacAddressTimes >= 3) return "";
        sTryGetMacAddressTimes++;
        if (wifi) mCachedMacAddress = wlan0Address();
        return mCachedMacAddress;
    }

    /** Official getLocalMacAddressOnM: "%02X:" bytes of wlan0, or null when wlan0 has no address. */
    private static String wlan0Address() {
        java.util.Enumeration<java.net.NetworkInterface> interfaces;
        try {
            interfaces = java.net.NetworkInterface.getNetworkInterfaces();
        } catch (java.net.SocketException e) {
            interfaces = null;
        }
        if (interfaces == null) return "";
        while (interfaces.hasMoreElements()) {
            java.net.NetworkInterface item = interfaces.nextElement();
            if (item == null) continue;
            byte[] address = null;
            try {
                address = item.getHardwareAddress();
            } catch (java.net.SocketException ignored) {
            }
            if (address == null || address.length == 0) continue;
            StringBuilder text = new StringBuilder();
            for (byte b : address) text.append(String.format("%02X:", b));
            if (text.length() > 0) text.deleteCharAt(text.length() - 1);
            if (TextUtils.equals("wlan0", item.getName())) return text.toString();
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    private static boolean connectedToWifi(Context context) {
        try {
            android.net.ConnectivityManager manager = (android.net.ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            android.net.NetworkInfo info = manager.getActiveNetworkInfo();
            return info != null && info.isConnected() && "WIFI".equalsIgnoreCase(info.getTypeName());
        } catch (Exception e) {
            return false;
        }
    }

    /** detect.PhoneGrade value; 1000 until the client has computed it, like the official default. */
    private static volatile int sDeviceGrade = 1000;
    public static void setDeviceGrade(int grade) { sDeviceGrade = grade; }

    /** Called by EncryptUtil.OORARNmSWI (XD). Official: PhoneGrade.a().d() + "". */
    public static String getDeviceType() {
        return sDeviceGrade + "";
    }

    /** xmutil.EmulatorUtil.isEmulator. */
    static boolean isEmulator() {
        try {
            if (property("ro.hardware").contains("goldfish") || "1".equals(property("ro.kernel.qemu")) || property("ro.product.model").equals("sdk")) return true;
            return Build.FINGERPRINT.toLowerCase().contains("vbox") || Build.FINGERPRINT.equalsIgnoreCase("sdk") || Build.MODEL.contains("google_sdk")
                    || Build.MODEL.contains("Emulator") || Build.MANUFACTURER.contains("Genymotion") || Build.PRODUCT.contains("google_sdk")
                    || Build.HARDWARE.equalsIgnoreCase("goldfish") || Build.BRAND.equalsIgnoreCase("generic");
        } catch (Exception e) {
            return false;
        }
    }

    private static String property(String key) {
        try {
            Class<?> c = Class.forName("android.os.SystemProperties");
            Object v = c.getMethod("get", String.class).invoke(null, key);
            return v == null ? "" : (String) v;
        } catch (Exception e) {
            return "";
        }
    }
}
