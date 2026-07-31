package com.kningc.serverlink.protocol.v1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class HmacSignerTest {
    @Test
    void matchesIndependentSha256VectorWithMinimumLengthKey() {
        byte[] secret = new byte[32];
        java.util.Arrays.fill(secret, (byte) 0x0b);

        String signature = new HmacSigner(secret)
            .sign("Hi There".getBytes(StandardCharsets.US_ASCII));

        assertEquals("GYpgfrRL+8aZA6Dxzyu9xboKo/PZrjwcejsWlqC2jPc=", signature);
    }

    @Test
    void rejectsShortSecrets() {
        assertThrows(IllegalArgumentException.class, () -> new HmacSigner(new byte[31]));
    }
}
