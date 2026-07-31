package com.kningc.serverlink.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class MessageSanitizerTest {
    private final MessageSanitizer sanitizer = new MessageSanitizer(200, 800);

    @Test
    void acceptsTwoHundredUnicodeCodePointsIncludingEmoji() {
        String input = "👨‍👩‍👧‍👦".repeat(20);
        sanitizer.sanitize(input);
    }

    @Test
    void rejectsCodePointByteAndControlBoundaries() {
        assertEquals("a".repeat(200), sanitizer.sanitize("a".repeat(200)));
        assertThrows(MessageSanitizer.InvalidMessageException.class,
            () -> sanitizer.sanitize("a".repeat(201)));
        assertThrows(MessageSanitizer.InvalidMessageException.class,
            () -> sanitizer.sanitize("hello\nworld"));
        assertThrows(MessageSanitizer.InvalidMessageException.class,
            () -> new MessageSanitizer(200, 5).sanitize("你好"));
    }

    @Test
    void removesMinecraftFormattingPairs() {
        assertEquals("红色", sanitizer.sanitize("§c红色"));
    }
}
