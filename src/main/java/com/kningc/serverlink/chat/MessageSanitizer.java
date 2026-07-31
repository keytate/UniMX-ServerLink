package com.kningc.serverlink.chat;

import java.nio.charset.StandardCharsets;

public final class MessageSanitizer {
    private final int maxCodePoints;
    private final int maxBytes;

    public MessageSanitizer(int maxCodePoints, int maxBytes) {
        this.maxCodePoints = maxCodePoints;
        this.maxBytes = maxBytes;
    }

    public String sanitize(String input) {
        if (input == null || input.isBlank()) {
            throw new InvalidMessageException("message_empty");
        }
        StringBuilder output = new StringBuilder(input.length());
        boolean skipFormatCode = false;
        for (int offset = 0; offset < input.length();) {
            int codePoint = input.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (skipFormatCode) {
                skipFormatCode = false;
                continue;
            }
            if (codePoint == '§') {
                skipFormatCode = true;
                continue;
            }
            if (isForbiddenControl(codePoint)) {
                throw new InvalidMessageException("message_control_character");
            }
            output.appendCodePoint(codePoint);
        }
        String result = output.toString().strip();
        if (result.isEmpty()) {
            throw new InvalidMessageException("message_empty");
        }
        if (result.codePointCount(0, result.length()) > maxCodePoints) {
            throw new InvalidMessageException("message_too_long");
        }
        if (result.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            throw new InvalidMessageException("message_too_many_bytes");
        }
        return result;
    }

    private static boolean isForbiddenControl(int codePoint) {
        return codePoint == 0 || codePoint == '\r' || codePoint == '\n'
            || Character.getType(codePoint) == Character.CONTROL;
    }

    public static final class InvalidMessageException extends IllegalArgumentException {
        private final String reasonCode;

        InvalidMessageException(String reasonCode) {
            super(reasonCode);
            this.reasonCode = reasonCode;
        }

        public String reasonCode() {
            return reasonCode;
        }
    }
}
