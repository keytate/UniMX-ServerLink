package com.kningc.serverlink.protocol.v1;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record UnsignedSnapshot(
    int protocolVersion,
    String type,
    String serverId,
    UUID snapshotId,
    long timestamp,
    String nonce,
    List<PlayerSnapshot> players
) {
    public UnsignedSnapshot {
        if (protocolVersion != 1) {
            throw new IllegalArgumentException("only protocolVersion 1 is supported");
        }
        if (!"snapshot".equals(type)) {
            throw new IllegalArgumentException("type must be snapshot");
        }
        Objects.requireNonNull(serverId, "serverId");
        Objects.requireNonNull(snapshotId, "snapshotId");
        Objects.requireNonNull(nonce, "nonce");
        players = List.copyOf(players);
        if (serverId.isBlank() || serverId.length() > 128) {
            throw new IllegalArgumentException("serverId must contain 1 to 128 characters");
        }
        if (nonce.length() < 16 || nonce.length() > 256) {
            throw new IllegalArgumentException("nonce must contain 16 to 256 characters");
        }
    }
}
