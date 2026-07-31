package com.kningc.serverlink.protocol.v2;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;

public final class EnvelopeCodec {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    public byte[] signingBytes(Envelope envelope) {
        JsonObject value = baseObject(envelope);
        return canonicalJson(value).getBytes(StandardCharsets.UTF_8);
    }

    public byte[] encode(Envelope envelope) {
        JsonObject value = baseObject(envelope);
        value.addProperty("signature", envelope.signature());
        return GSON.toJson(value).getBytes(StandardCharsets.UTF_8);
    }

    public Envelope decode(byte[] bytes) {
        String json = strictUtf8(bytes);
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                throw new ProtocolException("envelope must be a JSON object");
            }
            JsonObject value = parsed.getAsJsonObject();
            requireExactFields(value);
            return new Envelope(
                requiredInt(value, "protocolVersion"),
                UUID.fromString(requiredString(value, "messageId")),
                MessageType.fromWireName(requiredString(value, "type")),
                requiredString(value, "serverId"),
                requiredLong(value, "timestamp"),
                requiredLong(value, "expiresAt"),
                requiredObject(value, "payload"),
                requiredString(value, "signature")
            );
        } catch (ProtocolException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new ProtocolException("malformed v2 envelope", exception);
        }
    }

    private JsonObject baseObject(Envelope envelope) {
        JsonObject value = new JsonObject();
        value.addProperty("protocolVersion", envelope.protocolVersion());
        value.addProperty("messageId", envelope.messageId().toString());
        value.addProperty("type", envelope.type().wireName());
        value.addProperty("serverId", envelope.serverId());
        value.addProperty("timestamp", envelope.timestamp());
        value.addProperty("expiresAt", envelope.expiresAt());
        value.add("payload", envelope.payload());
        return value;
    }

    private static String canonicalJson(JsonElement value) {
        if (value.isJsonNull()) {
            return "null";
        }
        if (value.isJsonArray()) {
            StringBuilder result = new StringBuilder("[");
            for (JsonElement item : value.getAsJsonArray()) {
                if (result.length() > 1) {
                    result.append(',');
                }
                result.append(canonicalJson(item));
            }
            return result.append(']').toString();
        }
        if (value.isJsonObject()) {
            StringBuilder result = new StringBuilder("{");
            value.getAsJsonObject().entrySet().stream()
                .sorted(Comparator.comparing(Map.Entry::getKey))
                .forEach(entry -> {
                    if (result.length() > 1) {
                        result.append(',');
                    }
                    result.append(GSON.toJson(entry.getKey())).append(':').append(canonicalJson(entry.getValue()));
                });
            return result.append('}').toString();
        }
        JsonPrimitive primitive = value.getAsJsonPrimitive();
        if (primitive.isString()) {
            return GSON.toJson(primitive.getAsString());
        }
        if (primitive.isBoolean()) {
            return primitive.getAsBoolean() ? "true" : "false";
        }
        return new BigDecimal(primitive.getAsString()).stripTrailingZeros().toPlainString();
    }

    private static String strictUtf8(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
        } catch (CharacterCodingException exception) {
            throw new ProtocolException("frame is not valid UTF-8", exception);
        }
    }

    private static void requireExactFields(JsonObject value) {
        var allowed = java.util.Set.of(
            "protocolVersion", "messageId", "type", "serverId",
            "timestamp", "expiresAt", "payload", "signature"
        );
        if (!value.keySet().equals(allowed)) {
            throw new ProtocolException("envelope fields do not match v2 schema");
        }
    }

    private static String requiredString(JsonObject value, String name) {
        JsonElement element = value.get(name);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw new ProtocolException(name + " must be a string");
        }
        return element.getAsString();
    }

    private static int requiredInt(JsonObject value, String name) {
        long number = requiredLong(value, name);
        if (number < Integer.MIN_VALUE || number > Integer.MAX_VALUE) {
            throw new ProtocolException(name + " is out of range");
        }
        return (int) number;
    }

    private static long requiredLong(JsonObject value, String name) {
        JsonElement element = value.get(name);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw new ProtocolException(name + " must be an integer");
        }
        try {
            return element.getAsBigDecimal().longValueExact();
        } catch (ArithmeticException exception) {
            throw new ProtocolException(name + " must be an integer", exception);
        }
    }

    private static JsonObject requiredObject(JsonObject value, String name) {
        JsonElement element = value.get(name);
        if (element == null || !element.isJsonObject()) {
            throw new ProtocolException(name + " must be an object");
        }
        return element.getAsJsonObject();
    }
}
