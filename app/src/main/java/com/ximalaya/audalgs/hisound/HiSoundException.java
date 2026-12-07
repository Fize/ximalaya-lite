package com.ximalaya.audalgs.hisound;

/** Engine error with the original numeric code preserved; the native side constructs it as (int, String). */
public class HiSoundException extends Exception {
    public enum ErrorCode {
        Ok, Unknown, OutOfMemory, ClassNotFound, IncompatibleClass, PortNotFound, NegotiationFailed,
        InvalidConfig, InvalidValue, InvalidGraph, IllegalSeek, InvalidState, UnsupportedQuery,
        UnsupportedPortMethod, UnsupportedMediaFormat, UnrecognizedFileFormat, FileCorrupted,
        Interrupted, ParameterNotFound, ParameterAlreadyExists, TimeExpired, ModuleNotFound, NoClock
    }

    private final ErrorCode code;

    public HiSoundException(int code, String message) {
        super(message);
        this.code = ErrorCode.values()[code];
    }

    public ErrorCode getErrorCode() { return code; }
}
