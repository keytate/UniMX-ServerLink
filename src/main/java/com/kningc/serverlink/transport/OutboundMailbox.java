package com.kningc.serverlink.transport;

import com.kningc.serverlink.protocol.v2.Envelope;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;

public final class OutboundMailbox {
    private final int capacity;
    private final Clock clock;
    private final Deque<Envelope> messages = new ArrayDeque<>();

    public OutboundMailbox(int capacity, Clock clock) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.clock = clock;
    }

    public synchronized boolean offer(Envelope envelope) {
        discardExpired();
        if (messages.size() >= capacity) {
            return false;
        }
        messages.addLast(envelope);
        return true;
    }

    public synchronized Envelope poll() {
        discardExpired();
        return messages.pollFirst();
    }

    public synchronized int size() {
        discardExpired();
        return messages.size();
    }

    private void discardExpired() {
        long now = clock.instant().getEpochSecond();
        messages.removeIf(message -> message.expiresAt() < now);
    }
}
