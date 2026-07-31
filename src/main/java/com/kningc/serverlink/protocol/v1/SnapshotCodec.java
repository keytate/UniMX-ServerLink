package com.kningc.serverlink.protocol.v1;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.nio.charset.StandardCharsets;

/**
 * Protocol v1 signs the exact UTF-8 bytes emitted for UnsignedSnapshot, then appends
 * the base64 signature by serializing SignedSnapshot. Both peers must use this field
 * order and Gson's compact output for v1; whitespace or key reordering changes the MAC.
 */
public final class SnapshotCodec {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    public byte[] signingBytes(UnsignedSnapshot snapshot) {
        return GSON.toJson(snapshot).getBytes(StandardCharsets.UTF_8);
    }

    public byte[] encode(SignedSnapshot snapshot) {
        return GSON.toJson(snapshot).getBytes(StandardCharsets.UTF_8);
    }

    public Ack decodeAck(byte[] payload) {
        return GSON.fromJson(new String(payload, StandardCharsets.UTF_8), Ack.class);
    }
}
