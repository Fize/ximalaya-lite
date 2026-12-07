package com.ximalaya.audalgs.hisound;

/**
 * Java side of the hiSound effect pipeline, kept compatible with the shipped libhisound.so:
 * the native library registers these exact method names, so they must not be renamed.
 * Library load order is fixed: ijkffmpeg first, then hisound.
 */
public class Pipeline {
    public static final int STATE_UNINITIALIZED = 0;
    public static final int STATE_STOP = 1;
    public static final int STATE_PLAY = 2;
    public static final int STATE_PAUSE = 3;

    protected static boolean sLibrariesLoaded = false;
    protected static final LibLoader LOCAL_LIB_LOADER = new LibLoader() {
        @Override public void loadLibrary(String name) throws SecurityException, UnsatisfiedLinkError {
            System.loadLibrary(name);
        }
    };

    private long mNativePipeline = 0;

    public Pipeline() {
        loadLibrariesOnce(LOCAL_LIB_LOADER);
        native_globalInit();
    }

    protected static void loadLibrariesOnce(LibLoader loader) {
        synchronized (Pipeline.class) {
            if (!sLibrariesLoaded) {
                LibLoader target = loader == null ? LOCAL_LIB_LOADER : loader;
                target.loadLibrary("ijkffmpeg");
                target.loadLibrary("hisound");
                sLibrariesLoaded = true;
            }
        }
    }

    private native String native_createEffectsConfig(boolean z) throws Exception;
    private native String native_createLiveConfig() throws Exception;
    private native void native_globalInit();
    private native void native_initPipeline(String workPath, String configJson) throws Exception;
    private native void native_pause() throws Exception;
    private native void native_play() throws Exception;
    private native PullInfo native_pullPcm(byte[][] buffers, int offset, int numSamples, long timestamp) throws Exception;
    private native int native_pushPcm(byte[][] buffers, int offset, int numSamples, long timestamp, boolean endOfStream) throws Exception;
    private native void native_reinitModule(String workPath, String configJson) throws Exception;
    private native void native_release() throws Exception;
    private native void native_seek(long timestamp) throws Exception;
    private native void native_setDataSource(DataSource source) throws Exception;
    private native void native_setParameterChange(String module, String parameter, long index, float value, boolean immediate) throws Exception;
    private native void native_setState(int state) throws Exception;
    private native void native_stop() throws Exception;

    public String createEffectsConfig(boolean z) throws Exception { return native_createEffectsConfig(z); }
    public String createLiveConfig() throws Exception { return native_createLiveConfig(); }
    public void init(String workPath, String configJson) throws Exception { native_initPipeline(workPath, configJson); }
    public void play() throws Exception { native_play(); }
    public void pause() throws Exception { native_pause(); }
    public void stop() throws Exception { native_stop(); }
    public void seek(long timestamp) throws Exception { native_seek(timestamp); }
    public void release() throws Exception { native_release(); }
    public void setState(int state) throws Exception { native_setState(state); }
    public void setDataSource(DataSource source) throws Exception { native_setDataSource(source); }
    public void reinitModule(String workPath, String configJson) throws Exception { native_reinitModule(workPath, configJson); }
    public void setParameterChange(String module, String parameter, long index, float value, boolean immediate) throws Exception {
        native_setParameterChange(module, parameter, index, value, immediate);
    }
    public PullInfo pullPcm(byte[][] buffers, int offset, int numSamples, long timestamp) throws Exception {
        return native_pullPcm(buffers, offset, numSamples, timestamp);
    }
    public int pushPcm(byte[][] buffers, int offset, int numSamples, long timestamp, boolean endOfStream) throws Exception {
        return native_pushPcm(buffers, offset, numSamples, timestamp, endOfStream);
    }
}
