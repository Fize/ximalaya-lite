package com.ximalaya.audalgs.hisound;

public class OSException extends Exception {
    private final int code;

    public OSException(int code, String message) {
        super(message);
        this.code = code;
    }

    public int getErrorCode() { return code; }
}
