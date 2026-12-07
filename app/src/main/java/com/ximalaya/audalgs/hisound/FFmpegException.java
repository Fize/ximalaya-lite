package com.ximalaya.audalgs.hisound;

public class FFmpegException extends Exception {
    private final int code;

    public FFmpegException(int code, String message) {
        super(message);
        this.code = code;
    }

    public int getErrorCode() { return code; }
}
