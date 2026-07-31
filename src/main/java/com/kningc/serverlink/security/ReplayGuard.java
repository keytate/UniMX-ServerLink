package com.kningc.serverlink.security;

import java.time.Clock;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public final class ReplayGuard {
    private final int capacity;
    private final Clock clock;
    private final LinkedHashMap<UUID, Long> identifiers = new LinkedHashMap<>();

    public ReplayGuard(int capacity, Clock clock) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.clock = clock;
    }

    public synchronized boolean claim(UUID messageId, Instant retainUntil) {
        long now = clock.instant().getEpochSecond();
        prune(now);
        if (identifiers.containsKey(messageId)) {
            return false;
        }
        while (identifiers.size() >= capacity) {
            Iterator<UUID> iterator = identifiers.keySet().iterator();
            iterator.next();
            iterator.remove();
        }
        identifiers.put(messageId, Math.max(now, retainUntil.getEpochSecond()));
        return true;
    }

    public synchronized int size() {
        prune(clock.instant().getEpochSecond());
        return identifiers.size();
    }

    public synchronized void release(UUID messageId) {
        identifiers.remove(messageId);
    }

    private void prune(long now) {
        identifiers.entrySet().removeIf(entry -> entry.getValue() < now);
    }
}
