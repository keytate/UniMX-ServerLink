package com.kningc.serverlink.transport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kningc.serverlink.protocol.v2.Envelope;
import com.kningc.serverlink.protocol.v2.MessageType;
import com.kningc.serverlink.testing.MutableClock;
import com.google.gson.JsonObject;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OutboundMailboxTest {
    @Test
    void isBoundedAndDropsExpiredMessages() {
        MutableClock clock = new MutableClock(Instant.ofEpochSecond(100));
        OutboundMailbox mailbox = new OutboundMailbox(1, clock);
        assertTrue(mailbox.offer(message(100, 110)));
        assertFalse(mailbox.offer(message(100, 110)));
        assertEquals(1, mailbox.size());
        clock.advance(Duration.ofSeconds(11));
        assertNull(mailbox.poll());
        assertTrue(mailbox.offer(message(111, 120)));
    }

    private static Envelope message(long timestamp, long expiresAt) {
        return new Envelope(
            2, UUID.randomUUID(), MessageType.CHAT_MINECRAFT_TO_QQ, "server",
            timestamp, expiresAt, new JsonObject(), "signature");
    }
}
