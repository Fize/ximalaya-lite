package com.ximalaya.audalgs.hisound;
/** PCM/file data source used only when the engine pulls from a stream instead of pushed frames. */
public interface DataSource {
    int SEEK_START = 0;
    int SEEK_CURRENT = 1;
    int SEEK_END = 2;

    int read(byte[] buffer) throws Exception;

    long seek(int whence, long offset) throws Exception;

    long size() throws Exception;
}
