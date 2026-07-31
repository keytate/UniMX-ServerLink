package com.kningc.serverlink.chat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

public final class RateLimiter<K> {
    private static final Duration WINDOW = Duration.ofMinutes(1);
    private final Duration perKeyCooldown;
    private final int globalPerMinute;
    private final Clock clock;
    private final Map<K, Instant> lastAccepted = new HashMap<>();
    private final Deque<Instant> globalAccepted = new ArrayDeque<>();

    public RateLimiter(Duration perKeyCooldown, int globalPerMinute, Clock clock) {
        this.perKeyCooldown = perKeyCooldown;
        this.globalPerMinute = globalPerMinute;
        this.clock = clock;
    }

    public synchronized boolean tryAcquire(K key) {
        Instant now = clock.instant();
        Instant cutoff = now.minus(WINDOW);
        while (!globalAccepted.isEmpty() && !globalAccepted.peekFirst().isAfter(cutoff)) {
            globalAccepted.removeFirst();
        }
        Instant previous = lastAccepted.get(key);
        if (previous != null && now.isBefore(previous.plus(perKeyCooldown))) {
            return false;
        }
        if (globalAccepted.size() >= globalPerMinute) {
            return false;
        }
        lastAccepted.put(key, now);
        globalAccepted.addLast(now);
        if (lastAccepted.size() > 4096) {
            lastAccepted.entrySet().removeIf(entry -> entry.getValue().isBefore(cutoff));
        }
        return true;
    }
}
