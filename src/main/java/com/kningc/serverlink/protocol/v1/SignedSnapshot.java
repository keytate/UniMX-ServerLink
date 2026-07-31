package com.kningc.serverlink.protocol.v1;

import java.util.List;
import java.util.UUID;

public record SignedSnapshot(
    int protocolVersion,
    String type,
    String serverId,
    UUID snapshotId,
    long timestamp,
    String nonce,
    List<PlayerSnapshot> players,
    String signature
) {
    public static SignedSnapshot from(UnsignedSnapshot snapshot, String signature) {
        return new SignedSnapshot(
            snapshot.protocolVersion(),
            snapshot.type(),
            snapshot.serverId(),
            snapshot.snapshotId(),
            snapshot.timestamp(),
            snapshot.nonce(),
            snapshot.players(),
            signature
        );
    }
}
