package com.ximalaya.ting.android.encryptservice;

import android.content.Context;

/**
 * Official 9.4.74.3 DeviceTokenUtil. libencrypt.so (OORARNmSWI, the XD device info) resolves
 * getDeviceToken by exact name through JNI. No Xuid SDK is bundled, so like the official class
 * with no Xuid provider it always falls back to the native old device token.
 */
public final class DeviceTokenUtil {
    private static volatile String mDeviceToken;

    private DeviceTokenUtil() {}

    public static String getDeviceToken(Context context) {
        return context == null ? "" : getOldDeviceToken(context);
    }

    public static String getOldDeviceToken(Context context) {
        mDeviceToken = new EncryptUtil().deviceToken(context);
        return mDeviceToken;
    }
}
