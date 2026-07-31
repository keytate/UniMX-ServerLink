package com.kningc.serverlink.transport;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public final class LengthPrefixedFrames {
    private LengthPrefixedFrames() {
    }

    public static void write(OutputStream output, byte[] payload, int maxFrameBytes) throws IOException {
        validateLength(payload.length, maxFrameBytes);
        DataOutputStream data = new DataOutputStream(output);
        data.writeInt(payload.length);
        data.write(payload);
        data.flush();
    }

    public static byte[] read(InputStream input, int maxFrameBytes) throws IOException {
        DataInputStream data = new DataInputStream(input);
        final int length;
        try {
            length = data.readInt();
        } catch (EOFException exception) {
            throw new EOFException("connection closed before frame length");
        }
        validateLength(length, maxFrameBytes);
        byte[] payload = data.readNBytes(length);
        if (payload.length != length) {
            throw new EOFException("connection closed before complete frame payload");
        }
        return payload;
    }

    private static void validateLength(int length, int maxFrameBytes) throws IOException {
        if (length < 0 || length > maxFrameBytes) {
            throw new IOException("frame length " + length + " exceeds allowed range 0.." + maxFrameBytes);
        }
    }
}
