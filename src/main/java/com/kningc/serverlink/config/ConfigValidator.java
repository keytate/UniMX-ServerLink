package com.kningc.serverlink.config;

import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.regex.Pattern;

public final class ConfigValidator {
    private static final Pattern PIN = Pattern.compile("sha256/[A-Za-z0-9+/]{43}=");

    private ConfigValidator() {
    }

    public static RuntimeConfig load() {
        return load(System.getenv());
    }

    static RuntimeConfig load(Map<String, String> environment) {
        String serverId = requireText(ServerLinkConfig.SERVER_ID.get(), "server.serverId");
        RuntimeConfig.Features features = new RuntimeConfig.Features(
            ServerLinkConfig.STATS_ENABLED.get(),
            ServerLinkConfig.QQ_CHAT_ENABLED.get(),
            ServerLinkConfig.PLAYER_EVENTS_ENABLED.get(),
            ServerLinkConfig.DEATH_EVENTS_ENABLED.get(),
            ServerLinkConfig.ADVANCEMENTS_ENABLED.get(),
            ServerLinkConfig.SERVER_LIFECYCLE_ENABLED.get(),
            ServerLinkConfig.TELEMETRY_ENABLED.get()
        );

        String pin = ServerLinkConfig.TLS_PINNED_SPKI_SHA256.get();
        boolean integrationEnabled = features.stats() || features.qqChat();
        if (integrationEnabled && !PIN.matcher(pin).matches()) {
            throw new IllegalStateException("gateway.tlsPinnedSpkiSha256 must contain a valid sha256/base64 pin");
        }
        byte[] secret = resolveSecret(
            ServerLinkConfig.HMAC_SECRET.get(),
            ServerLinkConfig.HMAC_SECRET_ENV.get(),
            environment,
            integrationEnabled
        );

        String groupId = ServerLinkConfig.QQ_GROUP_ID.get().strip();
        if (features.qqChat() && groupId.isEmpty()) {
            throw new IllegalStateException("qqChat.groupId is required while QQ chat is enabled");
        }
        String format = requireText(ServerLinkConfig.QQ_TO_MINECRAFT_FORMAT.get(), "qqChat.qqToMinecraftFormat");
        validateFormat(format);

        RuntimeConfig.Gateway gateway = new RuntimeConfig.Gateway(
            requireText(ServerLinkConfig.HOST.get(), "gateway.host"),
            ServerLinkConfig.PORT.get(),
            Duration.ofSeconds(ServerLinkConfig.CONNECT_TIMEOUT_SECONDS.get()),
            Duration.ofSeconds(ServerLinkConfig.READ_TIMEOUT_SECONDS.get()),
            Duration.ofSeconds(ServerLinkConfig.HEARTBEAT_SECONDS.get()),
            ServerLinkConfig.MAX_FRAME_BYTES.get(),
            pin,
            secret
        );
        RuntimeConfig.QqChat chat = new RuntimeConfig.QqChat(
            groupId,
            format,
            ServerLinkConfig.MAX_CODE_POINTS.get(),
            ServerLinkConfig.MAX_TEXT_BYTES.get(),
            Duration.ofSeconds(ServerLinkConfig.MESSAGE_TTL_SECONDS.get()),
            Duration.ofSeconds(ServerLinkConfig.PER_PLAYER_COOLDOWN_SECONDS.get()),
            ServerLinkConfig.MAX_MESSAGES_PER_MINUTE.get(),
            ServerLinkConfig.REQUIRED_PERMISSION_LEVEL.get(),
            ServerLinkConfig.CHAT_QUEUE_CAPACITY.get()
        );
        return new RuntimeConfig(
            serverId,
            gateway,
            features,
            chat,
            Duration.ofSeconds(ServerLinkConfig.STATS_INTERVAL_SECONDS.get())
        );
    }

    static byte[] resolveSecret(
        String configuredSecret,
        String environmentName,
        Map<String, String> environment,
        boolean required
    ) {
        if (!required) {
            return new byte[0];
        }
        String envName = environmentName == null ? "" : environmentName.strip();
        String environmentSecret = envName.isEmpty() ? null : environment.get(envName);
        String encoded = environmentSecret != null && !environmentSecret.isBlank()
            ? environmentSecret.strip()
            : configuredSecret == null ? "" : configuredSecret.strip();
        if (encoded.isEmpty()) {
            throw new IllegalStateException(
                "gateway.hmacSecret must be set, or gateway.hmacSecretEnv must name a populated environment variable");
        }
        final byte[] secret;
        try {
            secret = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("configured HMAC secret is not valid base64", exception);
        }
        if (secret.length < 32) {
            throw new IllegalStateException("configured HMAC secret must decode to at least 32 bytes");
        }
        return secret;
    }

    private static String requireText(String value, String path) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(path + " must not be blank");
        }
        return value.strip();
    }

    private static void validateFormat(String format) {
        try {
            String rendered = format.formatted("sender", "message");
            if (!rendered.contains("sender") || !rendered.contains("message")) {
                throw new IllegalStateException(
                    "qqChat.qqToMinecraftFormat must include both string placeholders");
            }
            if (rendered.length() > 4096) {
                throw new IllegalStateException("qqChat.qqToMinecraftFormat produces excessive output");
            }
        } catch (RuntimeException exception) {
            throw new IllegalStateException("qqChat.qqToMinecraftFormat must accept exactly two string values", exception);
        }
    }

}
