package com.kningc.serverlink.transport;

import java.io.IOException;
import java.io.InputStream;

public final class FrameReader {
    private final InputStream input;
    private final int maxFrameBytes;

    public FrameReader(InputStream input, int maxFrameBytes) {
        this.input = input;
        this.maxFrameBytes = maxFrameBytes;
    }

    public byte[] read() throws IOException {
        return LengthPrefixedFrames.read(input, maxFrameBytes);
    }
}
