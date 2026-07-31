package com.kningc.serverlink.protocol.v2.payload;

import com.kningc.serverlink.protocol.v2.ProtocolException;
import com.google.gson.JsonObject;

public record QqToMinecraft(String groupId, String senderId, String senderName, String text) {
    public QqToMinecraft {
        if (blank(groupId) || groupId.length() > 256
            || blank(senderId) || senderId.length() > 256
            || blank(senderName) || text == null) {
            throw new ProtocolException("invalid QQ chat payload");
        }
    }

    public static QqToMinecraft fromJson(JsonObject value) {
        try {
            if (!value.keySet().equals(java.util.Set.of(
                "groupId", "senderId", "senderName", "text"))) {
                throw new ProtocolException("invalid QQ chat payload fields");
            }
            return new QqToMinecraft(
                value.get("groupId").getAsString(),
                value.get("senderId").getAsString(),
                value.get("senderName").getAsString(),
                value.get("text").getAsString()
            );
        } catch (RuntimeException exception) {
            throw new ProtocolException("invalid QQ chat payload", exception);
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
