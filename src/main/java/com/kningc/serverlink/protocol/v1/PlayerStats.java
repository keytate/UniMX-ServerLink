package com.kningc.serverlink.protocol.v1;

public record PlayerStats(
    long playTimeTicks,
    long deaths,
    long mobKills,
    long playerKills,
    long blocksMined,
    long blockItemUses,
    long distanceCentimeters
) {
    public PlayerStats {
        requireNonNegative(playTimeTicks, "playTimeTicks");
        requireNonNegative(deaths, "deaths");
        requireNonNegative(mobKills, "mobKills");
        requireNonNegative(playerKills, "playerKills");
        requireNonNegative(blocksMined, "blocksMined");
        requireNonNegative(blockItemUses, "blockItemUses");
        requireNonNegative(distanceCentimeters, "distanceCentimeters");
    }

    private static void requireNonNegative(long value, String field) {
        if (value < 0) {
            throw new IllegalArgumentException(field + " must be non-negative");
        }
    }
}
