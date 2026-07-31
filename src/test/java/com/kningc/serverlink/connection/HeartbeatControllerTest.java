package com.kningc.serverlink.connection;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class HeartbeatControllerTest {
    @Test
    void pingsAtIntervalAndTimesOutAfterThreeIntervals() {
        Instant start = Instant.ofEpochSecond(100);
        HeartbeatController heartbeat = new HeartbeatController(Duration.ofSeconds(30), start);
        assertFalse(heartbeat.shouldPing(start.plusSeconds(29)));
        assertTrue(heartbeat.shouldPing(start.plusSeconds(30)));
        heartbeat.pingSent(start.plusSeconds(30));
        assertFalse(heartbeat.shouldPing(start.plusSeconds(59)));
        assertFalse(heartbeat.timedOut(start.plusSeconds(90)));
        assertTrue(heartbeat.timedOut(start.plusSeconds(91)));
    }
}
