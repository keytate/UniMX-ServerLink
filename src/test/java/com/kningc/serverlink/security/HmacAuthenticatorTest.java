package com.kningc.serverlink.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kningc.serverlink.protocol.v2.Envelope;
import com.kningc.serverlink.protocol.v2.EnvelopeCodec;
import com.kningc.serverlink.protocol.v2.MessageType;
import com.google.gson.JsonObject;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class HmacAuthenticatorTest {
    @Test
    void matchesGoldenVectorAndRejectsTampering() {
        byte[] secret = new byte[32];
        for (int index = 0; index < secret.length; index++) {
            secret[index] = (byte) index;
        }
        JsonObject payload = new JsonObject();
        payload.addProperty("groupId", "123456");
        payload.addProperty("senderId", "42");
        payload.addProperty("senderName", "测试者");
        payload.addProperty("text", "你好 👋");
        Envelope unsigned = Envelope.unsigned(
            UUID.fromString("018f0000-0000-7000-8000-000000000002"),
            MessageType.CHAT_QQ_TO_MINECRAFT,
            "atm10-main",
            Instant.ofEpochSecond(1_785_391_200L),
            Instant.ofEpochSecond(1_785_391_260L),
            payload
        );
        HmacAuthenticator authenticator = new HmacAuthenticator(secret, new EnvelopeCodec());
        Envelope signed = authenticator.sign(unsigned);

        assertEquals("uhFAAR6BP6qW/wkgF66Fc3FOpfVqknq71ySxWknEazU=", signed.signature());
        assertTrue(authenticator.verify(signed));
        assertFalse(authenticator.verify(new Envelope(
            2, signed.messageId(), signed.type(), "other-server", signed.timestamp(),
            signed.expiresAt(), signed.payload(), signed.signature())));
    }
}
