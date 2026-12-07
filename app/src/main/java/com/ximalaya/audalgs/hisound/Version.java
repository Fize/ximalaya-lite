package com.ximalaya.audalgs.hisound;

/** Engine version. Effect packs declare min/max_sdk_version against these values. */
public class Version {
    private static native String native_getFullConfiguration();
    private static native String native_getGitCommit();
    private static native String native_getReleaseDate();
    private static native int native_getReleaseDay();
    private static native int native_getReleaseMonth();
    private static native int native_getReleaseYear();
    private static native String native_getVersion();
    private static native int native_getVersionMajor();
    private static native int native_getVersionMinor();
    private static native int native_getVersionPatch();
    private static native String native_getVersionPreRelease();

    private static void ensure() { Pipeline.loadLibrariesOnce(Pipeline.LOCAL_LIB_LOADER); }

    public static String getFullConfiguration() { ensure(); return native_getFullConfiguration(); }
    public static String getGitCommit() { ensure(); return native_getGitCommit(); }
    public static String getReleaseDate() { ensure(); return native_getReleaseDate(); }
    public static int getReleaseDay() { ensure(); return native_getReleaseDay(); }
    public static int getReleaseMonth() { ensure(); return native_getReleaseMonth(); }
    public static int getReleaseYear() { ensure(); return native_getReleaseYear(); }
    public static String getVersion() { ensure(); return native_getVersion(); }
    public static int getVersionMajor() { ensure(); return native_getVersionMajor(); }
    public static int getVersionMinor() { ensure(); return native_getVersionMinor(); }
    public static int getVersionPatch() { ensure(); return native_getVersionPatch(); }
    public static String getVersionPreRelease() { ensure(); return native_getVersionPreRelease(); }
}
