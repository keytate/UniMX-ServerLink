package com.kningc.serverlink.chat;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kningc.serverlink.testing.MutableClock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class RateLimiterTest {
    @Test
    void enforcesPerKeyCooldownAndGlobalWindow() {
        MutableClock clock = new MutableClock(Instant.EPOCH);
        RateLimiter<String> limiter = new RateLimiter<>(Duration.ofSeconds(10), 2, clock);
        assertTrue(limiter.tryAcquire("a"));
        assertFalse(limiter.tryAcquire("a"));
        assertTrue(limiter.tryAcquire("b"));
        assertFalse(limiter.tryAcquire("c"));
        clock.advance(Duration.ofSeconds(60));
        assertTrue(limiter.tryAcquire("a"));
    }
}
