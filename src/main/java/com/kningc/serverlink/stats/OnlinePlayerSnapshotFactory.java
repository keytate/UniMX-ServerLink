package com.kningc.serverlink.stats;

import com.kningc.serverlink.protocol.v1.PlayerSnapshot;
import com.kningc.serverlink.protocol.v1.PlayerStats;
import com.kningc.serverlink.protocol.v1.UnsignedSnapshot;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.BlockItem;

public final class OnlinePlayerSnapshotFactory {
    private static final List<ResourceLocation> DISTANCE_STATS = List.of(
        Stats.WALK_ONE_CM,
        Stats.CROUCH_ONE_CM,
        Stats.SPRINT_ONE_CM,
        Stats.WALK_ON_WATER_ONE_CM,
        Stats.FALL_ONE_CM,
        Stats.CLIMB_ONE_CM,
        Stats.FLY_ONE_CM,
        Stats.WALK_UNDER_WATER_ONE_CM,
        Stats.MINECART_ONE_CM,
        Stats.BOAT_ONE_CM,
        Stats.PIG_ONE_CM,
        Stats.HORSE_ONE_CM,
        Stats.AVIATE_ONE_CM,
        Stats.SWIM_ONE_CM,
        Stats.STRIDER_ONE_CM
    );

    private final String serverId;
    private final Clock clock;
    private final SecureRandom random;

    public OnlinePlayerSnapshotFactory(String serverId) {
        this(serverId, Clock.systemUTC(), new SecureRandom());
    }

    OnlinePlayerSnapshotFactory(String serverId, Clock clock, SecureRandom random) {
        this.serverId = serverId;
        this.clock = clock;
        this.random = random;
    }

    public UnsignedSnapshot create(MinecraftServer server) {
        if (!server.isSameThread()) {
            throw new IllegalStateException("online player statistics must be read on the server thread");
        }
        List<PlayerSnapshot> players = server.getPlayerList().getPlayers().stream()
            .map(this::snapshot)
            .toList();
        byte[] nonce = new byte[16];
        random.nextBytes(nonce);
        return new UnsignedSnapshot(
            1,
            "snapshot",
            serverId,
            UUID.randomUUID(),
            clock.instant().getEpochSecond(),
            Base64.getEncoder().encodeToString(nonce),
            players
        );
    }

    private PlayerSnapshot snapshot(ServerPlayer player) {
        ServerStatsCounter counter = player.getStats();
        long blocksMined = BuiltInRegistries.BLOCK.stream()
            .mapToLong(block -> counter.getValue(Stats.BLOCK_MINED.get(block)))
            .reduce(0, OnlinePlayerSnapshotFactory::saturatingAdd);
        long blockItemUses = BuiltInRegistries.ITEM.stream()
            .filter(BlockItem.class::isInstance)
            .mapToLong(item -> counter.getValue(Stats.ITEM_USED.get(item)))
            .reduce(0, OnlinePlayerSnapshotFactory::saturatingAdd);
        long distance = DISTANCE_STATS.stream()
            .mapToLong(stat -> counter.getValue(Stats.CUSTOM.get(stat)))
            .reduce(0, OnlinePlayerSnapshotFactory::saturatingAdd);

        return new PlayerSnapshot(
            player.getUUID(),
            player.getGameProfile().getName(),
            new PlayerStats(
                counter.getValue(Stats.CUSTOM.get(Stats.PLAY_TIME)),
                counter.getValue(Stats.CUSTOM.get(Stats.DEATHS)),
                counter.getValue(Stats.CUSTOM.get(Stats.MOB_KILLS)),
                counter.getValue(Stats.CUSTOM.get(Stats.PLAYER_KILLS)),
                blocksMined,
                blockItemUses,
                distance
            )
        );
    }

    private static long saturatingAdd(long left, long right) {
        if (right > 0 && left > Long.MAX_VALUE - right) {
            return Long.MAX_VALUE;
        }
        return left + right;
    }
}
