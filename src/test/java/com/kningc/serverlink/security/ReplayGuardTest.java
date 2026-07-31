package com.kningc.serverlink.security;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kningc.serverlink.testing.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReplayGuardTest {
    @Test
    void rejectsDuplicatesExpiresEntriesAndStaysBounded() {
        MutableClock clock = new MutableClock(Instant.ofEpochSecond(100));
        ReplayGuard guard = new ReplayGuard(2, clock);
        UUID first = UUID.randomUUID();

        assertTrue(guard.claim(first, Instant.ofEpochSecond(110)));
        assertFalse(guard.claim(first, Instant.ofEpochSecond(110)));
        assertTrue(guard.claim(UUID.randomUUID(), Instant.ofEpochSecond(110)));
        assertTrue(guard.claim(UUID.randomUUID(), Instant.ofEpochSecond(110)));
        assertTrue(guard.size() <= 2);

        clock.advance(Duration.ofSeconds(11));
        assertTrue(guard.claim(first, Instant.ofEpochSecond(120)));
    }

    @Test
    void retryableClaimsCanBeReleased() {
        MutableClock clock = new MutableClock(Instant.EPOCH);
        ReplayGuard guard = new ReplayGuard(2, clock);
        UUID id = UUID.randomUUID();
        assertTrue(guard.claim(id, Instant.ofEpochSecond(10)));
        guard.release(id);
        assertTrue(guard.claim(id, Instant.ofEpochSecond(10)));
    }
}
