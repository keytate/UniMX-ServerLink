package com.kningc.serverlink.protocol.v2;

import java.util.Arrays;

public enum MessageType {
    SESSION_HELLO("session.hello"),
    SESSION_READY("session.ready"),
    PING("ping"),
    PONG("pong"),
    CHAT_QQ_TO_MINECRAFT("chat.qq_to_minecraft"),
    CHAT_MINECRAFT_TO_QQ("chat.minecraft_to_qq"),
    ACK("ack"),
    ERROR("error");

    private final String wireName;

    MessageType(String wireName) {
        this.wireName = wireName;
    }

    public String wireName() {
        return wireName;
    }

    public static MessageType fromWireName(String value) {
        return Arrays.stream(values())
            .filter(type -> type.wireName.equals(value))
            .findFirst()
            .orElseThrow(() -> new ProtocolException("unknown message type"));
    }
}
