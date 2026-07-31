package com.kningc.serverlink.transport;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;

class LengthPrefixedFramesTest {
    @Test
    void roundTripsBigEndianFrame() throws IOException {
        byte[] payload = "你好, bridge".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        LengthPrefixedFrames.write(output, payload, 1024);

        byte[] frame = output.toByteArray();
        assertEquals(payload.length, ByteBuffer.wrap(frame, 0, 4).getInt());
        assertArrayEquals(payload, LengthPrefixedFrames.read(new ByteArrayInputStream(frame), 1024));
    }

    @Test
    void rejectsOversizedAndTruncatedFrames() {
        byte[] oversized = ByteBuffer.allocate(4).putInt(1025).array();
        assertThrows(IOException.class,
            () -> LengthPrefixedFrames.read(new ByteArrayInputStream(oversized), 1024));

        byte[] truncated = ByteBuffer.allocate(6).putInt(4).put((byte) 1).put((byte) 2).array();
        assertThrows(EOFException.class,
            () -> LengthPrefixedFrames.read(new ByteArrayInputStream(truncated), 1024));
    }
}
