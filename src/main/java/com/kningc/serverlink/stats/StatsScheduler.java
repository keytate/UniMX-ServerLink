package com.kningc.serverlink.stats;

import java.time.Duration;
import net.minecraft.server.MinecraftServer;

public final class StatsScheduler {
    private final long intervalTicks;
    private final OnlinePlayerSnapshotFactory factory;
    private final StatsSender sender;
    private long ticks;

    public StatsScheduler(Duration interval, OnlinePlayerSnapshotFactory factory, StatsSender sender) {
        intervalTicks = Math.max(1, interval.toSeconds() * 20);
        this.factory = factory;
        this.sender = sender;
    }

    public void tick(MinecraftServer server) {
        ticks++;
        if (ticks >= intervalTicks) {
            ticks = 0;
            sender.submit(factory.create(server));
        }
    }
}
