package com.kningc.serverlink.connection;

import java.time.Duration;
import java.time.Instant;

public final class HeartbeatController {
    private final Duration interval;
    private final Duration deadAfter;
    private Instant lastReceived;
    private Instant lastSent;

    public HeartbeatController(Duration interval, Instant started) {
        this.interval = interval;
        this.deadAfter = interval.multipliedBy(3);
        this.lastReceived = started;
        this.lastSent = started;
    }

    public void received(Instant now) {
        lastReceived = now;
    }

    public boolean shouldPing(Instant now) {
        return !now.isBefore(lastSent.plus(interval));
    }

    public void pingSent(Instant now) {
        lastSent = now;
    }

    public boolean timedOut(Instant now) {
        return now.isAfter(lastReceived.plus(deadAfter));
    }
}
