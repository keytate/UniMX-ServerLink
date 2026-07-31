package com.kningc.serverlink.protocol.v1;

import java.util.Objects;
import java.util.UUID;

public record PlayerSnapshot(UUID uuid, String name, PlayerStats stats) {
    public PlayerSnapshot {
        Objects.requireNonNull(uuid, "uuid");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(stats, "stats");
        if (name.isBlank() || name.length() > 64) {
            throw new IllegalArgumentException("name must contain 1 to 64 characters");
        }
    }
}
