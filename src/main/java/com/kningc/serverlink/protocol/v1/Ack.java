package com.kningc.serverlink.protocol.v1;

import java.util.UUID;

public record Ack(
    int protocolVersion,
    String type,
    UUID snapshotId,
    AckStatus status,
    String message
) {
}
