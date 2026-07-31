package com.kningc.serverlink.config;

import java.time.Duration;

public record RuntimeConfig(
    String serverId,
    Gateway gateway,
    Features features,
    QqChat qqChat,
    Duration statsInterval
) {
    public record Gateway(
        String host,
        int port,
        Duration connectTimeout,
        Duration readTimeout,
        Duration heartbeat,
        int maxFrameBytes,
        String pinnedSpkiSha256,
        byte[] hmacSecret
    ) {
        public Gateway {
            hmacSecret = hmacSecret.clone();
        }

        @Override
        public byte[] hmacSecret() {
            return hmacSecret.clone();
        }
    }

    public record Features(
        boolean stats,
        boolean qqChat,
        boolean playerEvents,
        boolean deathEvents,
        boolean advancements,
        boolean serverLifecycle,
        boolean telemetry
    ) {
    }

    public record QqChat(
        String groupId,
        String format,
        int maxCodePoints,
        int maxTextBytes,
        Duration messageTtl,
        Duration perPlayerCooldown,
        int maxMessagesPerMinute,
        int requiredPermissionLevel,
        int queueCapacity
    ) {
    }
}
