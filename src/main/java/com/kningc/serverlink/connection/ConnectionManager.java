package com.kningc.serverlink.connection;

import com.kningc.serverlink.config.RuntimeConfig;
import com.kningc.serverlink.protocol.v2.Ack;
import com.kningc.serverlink.protocol.v2.AckStatus;
import com.kningc.serverlink.protocol.v2.Envelope;
import com.kningc.serverlink.protocol.v2.EnvelopeCodec;
import com.kningc.serverlink.protocol.v2.MessageType;
import com.kningc.serverlink.protocol.v2.ProtocolException;
import com.kningc.serverlink.security.HmacAuthenticator;
import com.kningc.serverlink.security.ReplayGuard;
import com.kningc.serverlink.security.TlsContexts;
import com.kningc.serverlink.transport.FrameReader;
import com.kningc.serverlink.transport.FrameWriter;
import com.kningc.serverlink.transport.OutboundMailbox;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLSocket;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ConnectionManager implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(ConnectionManager.class);
    private static final Duration CLOCK_SKEW = Duration.ofSeconds(30);

    private final RuntimeConfig config;
    private final InboundMessageHandler handler;
    private final Clock clock;
    private final EnvelopeCodec codec = new EnvelopeCodec();
    private final HmacAuthenticator authenticator;
    private final ReplayGuard replayGuard;
    private final OutboundMailbox mailbox;
    private final ReconnectPolicy reconnectPolicy;
    private final Map<UUID, Envelope> awaitingAck = new ConcurrentHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean();
    private final AtomicReference<ConnectionState> state = new AtomicReference<>(ConnectionState.STOPPED);
    private volatile Thread thread;
    private volatile SSLSocket socket;

    public ConnectionManager(RuntimeConfig config, InboundMessageHandler handler) {
        this(config, handler, Clock.systemUTC(), ReconnectPolicy.defaults());
    }

    ConnectionManager(
        RuntimeConfig config,
        InboundMessageHandler handler,
        Clock clock,
        ReconnectPolicy reconnectPolicy
    ) {
        this.config = config;
        this.handler = handler;
        this.clock = clock;
        this.reconnectPolicy = reconnectPolicy;
        this.authenticator = new HmacAuthenticator(config.gateway().hmacSecret(), codec);
        this.replayGuard = new ReplayGuard(4096, clock);
        this.mailbox = new OutboundMailbox(config.qqChat().queueCapacity(), clock);
    }

    public synchronized void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        thread = Thread.ofPlatform().name("unimx-serverlink-gateway").daemon(true).start(this::run);
    }

    public boolean send(MessageType type, JsonObject payload, Duration ttl) {
        if (!running.get()) {
            return false;
        }
        Instant now = clock.instant();
        Envelope envelope = authenticator.sign(Envelope.unsigned(
            UUID.randomUUID(), type, config.serverId(), now, now.plus(ttl), payload));
        return mailbox.offer(envelope);
    }

    public boolean isReady() {
        return state.get() == ConnectionState.READY;
    }

    public ConnectionState state() {
        return state.get();
    }

    private void run() {
        int failedAttempts = 0;
        while (running.get()) {
            try {
                state.set(ConnectionState.CONNECTING);
                connectAndServe();
                failedAttempts = 0;
            } catch (Exception exception) {
                if (running.get()) {
                    LOGGER.warn("Gateway connection failed: {}", safeReason(exception));
                }
            }
            if (!running.get()) {
                break;
            }
            state.set(ConnectionState.BACKING_OFF);
            sleep(reconnectPolicy.delay(failedAttempts++));
        }
        state.set(ConnectionState.STOPPED);
    }

    private void connectAndServe() throws IOException {
        RuntimeConfig.Gateway gateway = config.gateway();
        SSLSocket current = TlsContexts.connectPinned(
            gateway.host(),
            gateway.port(),
            gateway.connectTimeout(),
            Duration.ofSeconds(1),
            gateway.pinnedSpkiSha256()
        );
        socket = current;
        try (current) {
            FrameReader reader = new FrameReader(current.getInputStream(), gateway.maxFrameBytes());
            FrameWriter writer = new FrameWriter(current.getOutputStream(), gateway.maxFrameBytes());
            state.set(ConnectionState.AUTHENTICATING);
            writeSystemMessage(writer, MessageType.SESSION_HELLO, new JsonObject());
            HeartbeatController heartbeat = new HeartbeatController(gateway.heartbeat(), clock.instant());

            while (running.get()) {
                flushOne(writer);
                Instant now = clock.instant();
                if (heartbeat.shouldPing(now)) {
                    writeSystemMessage(writer, MessageType.PING, new JsonObject());
                    heartbeat.pingSent(now);
                }
                if (heartbeat.timedOut(now)) {
                    throw new IOException("gateway heartbeat timed out");
                }
                try {
                    Envelope incoming = codec.decode(reader.read());
                    heartbeat.received(clock.instant());
                    process(incoming, writer);
                } catch (SocketTimeoutException timeout) {
                    // A fully idle one-second read is expected; it keeps writes and heartbeats responsive.
                }
            }
        } finally {
            socket = null;
            awaitingAck.forEach((id, message) -> {
                if (awaitingAck.remove(id, message) && !message.expired(clock.instant())) {
                    mailbox.offer(message);
                }
            });
        }
    }

    private void process(Envelope incoming, FrameWriter writer) throws IOException {
        if (!config.serverId().equals(incoming.serverId()) || !authenticator.verify(incoming)) {
            throw new ProtocolException("gateway authentication failed");
        }
        Instant now = clock.instant();
        if (incoming.timestamp() > now.plus(CLOCK_SKEW).getEpochSecond()) {
            writeAck(writer, incoming.messageId(), AckStatus.rejected, "future_timestamp");
            return;
        }
        if (incoming.expired(now)) {
            writeAck(writer, incoming.messageId(), AckStatus.expired, "expired");
            return;
        }

        switch (incoming.type()) {
            case SESSION_READY -> state.set(ConnectionState.READY);
            case PING -> writeSystemMessage(writer, MessageType.PONG, new JsonObject());
            case PONG -> { }
            case ERROR -> LOGGER.warn("Gateway reported a protocol error");
            case ACK -> processAck(Ack.fromPayload(incoming.payload()));
            case CHAT_QQ_TO_MINECRAFT -> {
                if (!replayGuard.claim(incoming.messageId(), Instant.ofEpochSecond(incoming.expiresAt()))) {
                    writeAck(writer, incoming.messageId(), AckStatus.duplicate, "duplicate");
                    return;
                }
                Ack result = handler.handle(incoming);
                if (result.status().retryable()) {
                    replayGuard.release(incoming.messageId());
                }
                writeAck(writer, result.messageId(), result.status(), result.reasonCode());
            }
            default -> writeAck(writer, incoming.messageId(), AckStatus.rejected, "direction_not_allowed");
        }
    }

    private void processAck(Ack ack) {
        Envelope sent = awaitingAck.remove(ack.messageId());
        if (sent != null && ack.status().retryable() && !sent.expired(clock.instant())) {
            mailbox.offer(sent);
        }
    }

    private void flushOne(FrameWriter writer) throws IOException {
        if (state.get() != ConnectionState.READY) {
            return;
        }
        Envelope outgoing = mailbox.poll();
        if (outgoing != null) {
            writer.write(codec.encode(outgoing));
            awaitingAck.put(outgoing.messageId(), outgoing);
        }
    }

    private void writeAck(FrameWriter writer, UUID id, AckStatus status, String reason) throws IOException {
        writeSystemMessage(writer, MessageType.ACK, new Ack(id, status, reason).toPayload());
    }

    private void writeSystemMessage(FrameWriter writer, MessageType type, JsonObject payload) throws IOException {
        Instant now = clock.instant();
        Envelope message = authenticator.sign(Envelope.unsigned(
            UUID.randomUUID(), type, config.serverId(), now, now.plusSeconds(60), payload));
        writer.write(codec.encode(message));
    }

    private void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private static String safeReason(Exception exception) {
        return exception.getClass().getSimpleName();
    }

    @Override
    public synchronized void close() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        state.set(ConnectionState.CLOSING);
        SSLSocket current = socket;
        if (current != null) {
            try {
                current.close();
            } catch (IOException ignored) {
                // Closing is best effort.
            }
        }
        Thread currentThread = thread;
        if (currentThread != null) {
            currentThread.interrupt();
            try {
                currentThread.join(5000);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        }
        state.set(ConnectionState.STOPPED);
    }
}
