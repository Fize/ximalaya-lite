package com.ximalaya.audalgs.hisound;
/** Result of one pull: number of samples produced, presentation timestamp and end-of-stream flag. */
public class PullInfo {
    private final boolean eos;
    private final int samples;
    private final long timestamp;

    public PullInfo() { this(false, 0, 0L); }

    public PullInfo(boolean eos, int samples, long timestamp) {
        this.eos = eos;
        this.samples = samples;
        this.timestamp = timestamp;
    }

    public int getNumSamples() { return samples; }

    public long getTimestamp() { return timestamp; }

    public boolean isEos() { return eos; }

    @Override public String toString() { return "PullInfo{eos=" + eos + ", samples=" + samples + ", ts=" + timestamp + "}"; }
}
