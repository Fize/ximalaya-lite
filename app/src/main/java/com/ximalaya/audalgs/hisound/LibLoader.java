package com.ximalaya.audalgs.hisound;
/** Loads the engine's native libraries; kept as an interface because the original exposes one. */
public interface LibLoader {
    void loadLibrary(String name) throws SecurityException, UnsatisfiedLinkError;
}
