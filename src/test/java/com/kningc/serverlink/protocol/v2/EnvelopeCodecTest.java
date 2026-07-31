package com.kningc.serverlink.protocol.v2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EnvelopeCodecTest {
    private final EnvelopeCodec codec = new EnvelopeCodec();

    @Test
    void canonicalSigningInputMatchesGoldenVector() {
        String expected = "{\"expiresAt\":1785391260,"
            + "\"messageId\":\"018f0000-0000-7000-8000-000000000002\","
            + "\"payload\":{\"groupId\":\"123456\",\"senderId\":\"42\","
            + "\"senderName\":\"测试者\",\"text\":\"你好 👋\"},"
            + "\"protocolVersion\":2,\"serverId\":\"atm10-main\","
            + "\"timestamp\":1785391200,\"type\":\"chat.qq_to_minecraft\"}";

        assertEquals(expected, new String(codec.signingBytes(goldenEnvelope()), StandardCharsets.UTF_8));
    }

    @Test
    void signedEnvelopeRoundTrips() {
        Envelope signed = goldenEnvelope().withSignature("test-signature");
        assertEquals(signed, codec.decode(codec.encode(signed)));
    }

    @Test
    void rejectsUnknownTypesFieldsAndMalformedUtf8() {
        String valid = new String(codec.encode(goldenEnvelope().withSignature("x")), StandardCharsets.UTF_8);
        assertThrows(ProtocolException.class,
            () -> codec.decode(valid.replace("chat.qq_to_minecraft", "execute_command")
                .getBytes(StandardCharsets.UTF_8)));
        assertThrows(ProtocolException.class,
            () -> codec.decode(valid.replace("\"signature\"", "\"extra\":1,\"signature\"")
                .getBytes(StandardCharsets.UTF_8)));
        assertThrows(ProtocolException.class, () -> codec.decode(new byte[] {(byte) 0xC3, 0x28}));
    }

    static Envelope goldenEnvelope() {
        JsonObject payload = new JsonObject();
        payload.addProperty("groupId", "123456");
        payload.addProperty("senderId", "42");
        payload.addProperty("senderName", "测试者");
        payload.addProperty("text", "你好 👋");
        return Envelope.unsigned(
            UUID.fromString("018f0000-0000-7000-8000-000000000002"),
            MessageType.CHAT_QQ_TO_MINECRAFT,
            "atm10-main",
            Instant.ofEpochSecond(1_785_391_200L),
            Instant.ofEpochSecond(1_785_391_260L),
            payload
        );
    }
}
