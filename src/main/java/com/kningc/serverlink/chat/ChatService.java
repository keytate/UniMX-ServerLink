package com.kningc.serverlink.chat;

import com.kningc.serverlink.config.RuntimeConfig;
import com.kningc.serverlink.connection.ConnectionManager;
import com.kningc.serverlink.connection.InboundMessageHandler;
import com.kningc.serverlink.protocol.v2.Ack;
import com.kningc.serverlink.protocol.v2.AckStatus;
import com.kningc.serverlink.protocol.v2.Envelope;
import com.kningc.serverlink.protocol.v2.MessageType;
import com.kningc.serverlink.protocol.v2.payload.MinecraftToQq;
import com.kningc.serverlink.protocol.v2.payload.QqToMinecraft;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

public final class ChatService implements InboundMessageHandler {
    public enum SendResult {
        SENT,
        CONNECTION_UNAVAILABLE,
        RATE_LIMITED,
        INVALID_MESSAGE,
        QUEUE_FULL
    }

    private final RuntimeConfig.QqChat config;
    private final Executor mainThread;
    private final Consumer<String> broadcaster;
    private final MessageSanitizer sanitizer;
    private final RateLimiter<UUID> outboundRateLimiter;
    private final RateLimiter<String> inboundRateLimiter;
    private final AtomicInteger pendingMainThreadMessages = new AtomicInteger();
    private volatile ConnectionManager connection;

    public ChatService(
        RuntimeConfig.QqChat config,
        Executor mainThread,
        Consumer<String> broadcaster,
        Clock clock
    ) {
        this.config = config;
        this.mainThread = mainThread;
        this.broadcaster = broadcaster;
        this.sanitizer = new MessageSanitizer(config.maxCodePoints(), config.maxTextBytes());
        this.outboundRateLimiter = new RateLimiter<>(
            config.perPlayerCooldown(), config.maxMessagesPerMinute(), clock);
        this.inboundRateLimiter = new RateLimiter<>(
            Duration.ZERO, config.maxMessagesPerMinute(), clock);
    }

    public void attach(ConnectionManager manager) {
        if (connection != null) {
            throw new IllegalStateException("connection manager already attached");
        }
        connection = manager;
    }

    public SendResult sendFromMinecraft(UUID playerUuid, String playerName, String text) {
        final String safeName;
        final String safeText;
        try {
            safeName = sanitizer.sanitize(playerName);
            safeText = sanitizer.sanitize(text);
        } catch (MessageSanitizer.InvalidMessageException exception) {
            return SendResult.INVALID_MESSAGE;
        }
        ConnectionManager manager = connection;
        if (manager == null || !manager.isReady()) {
            return SendResult.CONNECTION_UNAVAILABLE;
        }
        if (!outboundRateLimiter.tryAcquire(playerUuid)) {
            return SendResult.RATE_LIMITED;
        }
        boolean queued = manager.send(
            MessageType.CHAT_MINECRAFT_TO_QQ,
            new MinecraftToQq(playerUuid, safeName, safeText).toJson(),
            config.messageTtl()
        );
        return queued ? SendResult.SENT : SendResult.QUEUE_FULL;
    }

    @Override
    public Ack handle(Envelope envelope) {
        if (envelope.type() != MessageType.CHAT_QQ_TO_MINECRAFT) {
            return new Ack(envelope.messageId(), AckStatus.rejected, "type_not_supported");
        }
        QqToMinecraft incoming;
        try {
            incoming = QqToMinecraft.fromJson(envelope.payload());
        } catch (RuntimeException exception) {
            return new Ack(envelope.messageId(), AckStatus.rejected, "invalid_payload");
        }
        if (!config.groupId().equals(incoming.groupId())) {
            return new Ack(envelope.messageId(), AckStatus.rejected, "group_not_bound");
        }
        final String sender;
        final String text;
        try {
            sender = sanitizer.sanitize(incoming.senderName());
            text = sanitizer.sanitize(incoming.text());
        } catch (MessageSanitizer.InvalidMessageException exception) {
            return new Ack(envelope.messageId(), AckStatus.rejected, exception.reasonCode());
        }
        if (!reserveMainThreadSlot()) {
            return new Ack(envelope.messageId(), AckStatus.busy, "main_thread_queue_full");
        }
        if (!inboundRateLimiter.tryAcquire(incoming.groupId())) {
            pendingMainThreadMessages.decrementAndGet();
            return new Ack(envelope.messageId(), AckStatus.rejected, "rate_limited");
        }
        try {
            mainThread.execute(() -> {
                try {
                    broadcaster.accept(config.format().formatted(sender, text));
                } finally {
                    pendingMainThreadMessages.decrementAndGet();
                }
            });
        } catch (RuntimeException exception) {
            pendingMainThreadMessages.decrementAndGet();
            return new Ack(envelope.messageId(), AckStatus.server_error, "main_thread_unavailable");
        }
        return new Ack(envelope.messageId(), AckStatus.accepted, "");
    }

    private boolean reserveMainThreadSlot() {
        while (true) {
            int current = pendingMainThreadMessages.get();
            if (current >= config.queueCapacity()) {
                return false;
            }
            if (pendingMainThreadMessages.compareAndSet(current, current + 1)) {
                return true;
            }
        }
    }
}
