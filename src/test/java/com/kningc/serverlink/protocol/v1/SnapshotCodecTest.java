package com.kningc.serverlink.protocol.v1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SnapshotCodecTest {
    @Test
    void signingPayloadHasStableFieldOrderAndNoSignature() {
        UnsignedSnapshot snapshot = new UnsignedSnapshot(
            1,
            "snapshot",
            "atm10-main",
            UUID.fromString("018f0000-0000-7000-8000-000000000001"),
            1_785_391_200L,
            "MDEyMzQ1Njc4OWFiY2RlZg==",
            List.of(new PlayerSnapshot(
                UUID.fromString("8667ba71-b85a-4004-af54-457a9734eed7"),
                "Steve",
                new PlayerStats(1_728_000, 5, 362, 2, 18_293, 7_362, 123_456)
            ))
        );

        String json = new String(new SnapshotCodec().signingBytes(snapshot), StandardCharsets.UTF_8);

        assertEquals(
            "{\"protocolVersion\":1,\"type\":\"snapshot\",\"serverId\":\"atm10-main\","
                + "\"snapshotId\":\"018f0000-0000-7000-8000-000000000001\","
                + "\"timestamp\":1785391200,\"nonce\":\"MDEyMzQ1Njc4OWFiY2RlZg==\","
                + "\"players\":[{\"uuid\":\"8667ba71-b85a-4004-af54-457a9734eed7\","
                + "\"name\":\"Steve\",\"stats\":{\"playTimeTicks\":1728000,\"deaths\":5,"
                + "\"mobKills\":362,\"playerKills\":2,\"blocksMined\":18293,"
                + "\"blockItemUses\":7362,\"distanceCentimeters\":123456}}]}",
            json
        );
        assertFalse(json.contains("signature"));
    }
}
