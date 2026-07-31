package com.kningc.serverlink.protocol.v2;

import com.google.gson.JsonObject;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record Envelope(
    int protocolVersion,
    UUID messageId,
    MessageType type,
    String serverId,
    long timestamp,
    long expiresAt,
    JsonObject payload,
    String signature
) {
    public Envelope {
        if (protocolVersion != 2) {
            throw new ProtocolException("unsupported protocol version");
        }
        Objects.requireNonNull(messageId, "messageId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(serverId, "serverId");
        Objects.requireNonNull(payload, "payload");
        Objects.requireNonNull(signature, "signature");
        if (serverId.isBlank() || serverId.length() > 128) {
            throw new ProtocolException("invalid serverId");
        }
        if (timestamp <= 0 || expiresAt < timestamp) {
            throw new ProtocolException("invalid message lifetime");
        }
        payload = payload.deepCopy();
    }

    @Override
    public JsonObject payload() {
        return payload.deepCopy();
    }

    public boolean expired(Instant now) {
        return expiresAt < now.getEpochSecond();
    }

    public static Envelope unsigned(
        UUID messageId,
        MessageType type,
        String serverId,
        Instant now,
        Instant expiresAt,
        JsonObject payload
    ) {
        return new Envelope(2, messageId, type, serverId, now.getEpochSecond(),
            expiresAt.getEpochSecond(), payload, "");
    }

    public Envelope withSignature(String value) {
        return new Envelope(protocolVersion, messageId, type, serverId, timestamp, expiresAt, payload, value);
    }
}
