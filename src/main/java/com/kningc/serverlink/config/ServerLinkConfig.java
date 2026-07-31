package com.kningc.serverlink.config;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class ServerLinkConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    public static final ModConfigSpec.ConfigValue<String> SERVER_ID;
    public static final ModConfigSpec.IntValue STATS_INTERVAL_SECONDS;
    public static final ModConfigSpec.ConfigValue<String> HOST;
    public static final ModConfigSpec.IntValue PORT;
    public static final ModConfigSpec.IntValue CONNECT_TIMEOUT_SECONDS;
    public static final ModConfigSpec.IntValue READ_TIMEOUT_SECONDS;
    public static final ModConfigSpec.IntValue HEARTBEAT_SECONDS;
    public static final ModConfigSpec.IntValue MAX_FRAME_BYTES;
    public static final ModConfigSpec.ConfigValue<String> TLS_PINNED_SPKI_SHA256;
    public static final ModConfigSpec.ConfigValue<String> HMAC_SECRET;
    public static final ModConfigSpec.ConfigValue<String> HMAC_SECRET_ENV;
    public static final ModConfigSpec.BooleanValue STATS_ENABLED;
    public static final ModConfigSpec.BooleanValue QQ_CHAT_ENABLED;
    public static final ModConfigSpec.BooleanValue PLAYER_EVENTS_ENABLED;
    public static final ModConfigSpec.BooleanValue DEATH_EVENTS_ENABLED;
    public static final ModConfigSpec.BooleanValue ADVANCEMENTS_ENABLED;
    public static final ModConfigSpec.BooleanValue SERVER_LIFECYCLE_ENABLED;
    public static final ModConfigSpec.BooleanValue TELEMETRY_ENABLED;
    public static final ModConfigSpec.ConfigValue<String> QQ_GROUP_ID;
    public static final ModConfigSpec.ConfigValue<String> QQ_TO_MINECRAFT_FORMAT;
    public static final ModConfigSpec.IntValue MAX_CODE_POINTS;
    public static final ModConfigSpec.IntValue MAX_TEXT_BYTES;
    public static final ModConfigSpec.IntValue MESSAGE_TTL_SECONDS;
    public static final ModConfigSpec.IntValue PER_PLAYER_COOLDOWN_SECONDS;
    public static final ModConfigSpec.IntValue MAX_MESSAGES_PER_MINUTE;
    public static final ModConfigSpec.IntValue REQUIRED_PERMISSION_LEVEL;
    public static final ModConfigSpec.IntValue CHAT_QUEUE_CAPACITY;

    static {
        BUILDER.push("server");
        SERVER_ID = BUILDER
            .comment("Stable receiver-side identifier for this Minecraft server.")
            .define("serverId", "change-me");
        BUILDER.pop();

        BUILDER.push("stats");
        STATS_INTERVAL_SECONDS = BUILDER
            .comment("Full snapshot interval. Minimum 30 seconds.")
            .defineInRange("intervalSeconds", 120, 30, 86400);
        BUILDER.pop();

        BUILDER.push("gateway");
        HOST = BUILDER.define("host", "127.0.0.1");
        PORT = BUILDER.defineInRange("port", 9443, 1, 65535);
        CONNECT_TIMEOUT_SECONDS = BUILDER.defineInRange("connectTimeoutSeconds", 5, 1, 60);
        READ_TIMEOUT_SECONDS = BUILDER.defineInRange("readTimeoutSeconds", 45, 5, 120);
        HEARTBEAT_SECONDS = BUILDER.defineInRange("heartbeatSeconds", 30, 5, 60);
        MAX_FRAME_BYTES = BUILDER.defineInRange("maxFrameBytes", 2_097_152, 1024, 16_777_216);
        TLS_PINNED_SPKI_SHA256 = BUILDER
            .comment("Required SHA-256 pin of the receiver SubjectPublicKeyInfo, formatted sha256/<base64>.")
            .define("tlsPinnedSpkiSha256", "sha256/CHANGE_ME");
        HMAC_SECRET = BUILDER
            .comment(
                "Base64-encoded shared secret of at least 32 bytes. Keep this server-only TOML private.",
                "Used only when hmacSecretEnv is unset or its environment variable is absent.")
            .define("hmacSecret", "");
        HMAC_SECRET_ENV = BUILDER
            .comment(
                "Optional environment variable containing the base64 secret.",
                "When present, its value overrides gateway.hmacSecret.")
            .define("hmacSecretEnv", "UNIMX_SERVERLINK_HMAC_SECRET");
        BUILDER.pop();

        BUILDER.push("features");
        STATS_ENABLED = BUILDER.define("stats", true);
        QQ_CHAT_ENABLED = BUILDER.define("qqChat", false);
        PLAYER_EVENTS_ENABLED = BUILDER.define("playerEvents", false);
        DEATH_EVENTS_ENABLED = BUILDER.define("deathEvents", false);
        ADVANCEMENTS_ENABLED = BUILDER.define("advancements", false);
        SERVER_LIFECYCLE_ENABLED = BUILDER.define("serverLifecycle", false);
        TELEMETRY_ENABLED = BUILDER.define("telemetry", false);
        BUILDER.pop();

        BUILDER.push("qqChat");
        QQ_GROUP_ID = BUILDER.define("groupId", "");
        QQ_TO_MINECRAFT_FORMAT = BUILDER.define("qqToMinecraftFormat", "群消息 - %s：%s");
        MAX_CODE_POINTS = BUILDER.defineInRange("maxCodePoints", 200, 1, 1000);
        MAX_TEXT_BYTES = BUILDER.defineInRange("maxTextBytes", 800, 4, 4096);
        MESSAGE_TTL_SECONDS = BUILDER.defineInRange("messageTtlSeconds", 60, 5, 300);
        PER_PLAYER_COOLDOWN_SECONDS = BUILDER.defineInRange("perPlayerCooldownSeconds", 10, 0, 3600);
        MAX_MESSAGES_PER_MINUTE = BUILDER.defineInRange("maxMessagesPerMinute", 30, 1, 600);
        REQUIRED_PERMISSION_LEVEL = BUILDER.defineInRange("requiredPermissionLevel", 0, 0, 4);
        CHAT_QUEUE_CAPACITY = BUILDER.defineInRange("queueCapacity", 100, 1, 1000);
        BUILDER.pop();
    }

    public static final ModConfigSpec SPEC = BUILDER.build();

    private ServerLinkConfig() {
    }
}
