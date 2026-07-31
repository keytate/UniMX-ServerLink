package com.kningc.serverlink.protocol.v2;

import com.google.gson.JsonObject;
import java.util.UUID;

public record Ack(UUID messageId, AckStatus status, String reasonCode) {
    public Ack {
        if (messageId == null || status == null || reasonCode == null || reasonCode.length() > 64) {
            throw new ProtocolException("invalid ack payload");
        }
    }

    public JsonObject toPayload() {
        JsonObject payload = new JsonObject();
        payload.addProperty("messageId", messageId.toString());
        payload.addProperty("status", status.name());
        payload.addProperty("reasonCode", reasonCode);
        return payload;
    }

    public static Ack fromPayload(JsonObject payload) {
        try {
            if (!payload.keySet().equals(java.util.Set.of("messageId", "status", "reasonCode"))) {
                throw new ProtocolException("invalid ack payload fields");
            }
            return new Ack(
                UUID.fromString(payload.get("messageId").getAsString()),
                AckStatus.valueOf(payload.get("status").getAsString()),
                payload.get("reasonCode").getAsString()
            );
        } catch (RuntimeException exception) {
            throw new ProtocolException("invalid ack payload", exception);
        }
    }
}
