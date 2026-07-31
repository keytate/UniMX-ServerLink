package com.kningc.serverlink.transport;

import java.io.IOException;
import java.io.OutputStream;

public final class FrameWriter {
    private final OutputStream output;
    private final int maxFrameBytes;

    public FrameWriter(OutputStream output, int maxFrameBytes) {
        this.output = output;
        this.maxFrameBytes = maxFrameBytes;
    }

    public void write(byte[] payload) throws IOException {
        LengthPrefixedFrames.write(output, payload, maxFrameBytes);
    }
}
