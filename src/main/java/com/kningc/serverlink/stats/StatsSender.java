package com.kningc.serverlink.stats;

import com.kningc.serverlink.config.RuntimeConfig;
import com.kningc.serverlink.protocol.v1.Ack;
import com.kningc.serverlink.protocol.v1.HmacSigner;
import com.kningc.serverlink.protocol.v1.SignedSnapshot;
import com.kningc.serverlink.protocol.v1.SnapshotCodec;
import com.kningc.serverlink.protocol.v1.UnsignedSnapshot;
import com.kningc.serverlink.security.TlsContexts;
import com.kningc.serverlink.transport.LengthPrefixedFrames;
import com.kningc.serverlink.transport.RetryPolicy;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLSocket;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class StatsSender implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(StatsSender.class);
    private final RuntimeConfig.Gateway gateway;
    private final SnapshotCodec codec = new SnapshotCodec();
    private final HmacSigner signer;
    private final AtomicReference<UnsignedSnapshot> latest = new AtomicReference<>();
    private final AtomicBoolean running = new AtomicBoolean();
    private final Semaphore available = new Semaphore(0);
    private volatile Thread thread;
    private volatile SSLSocket socket;

    public StatsSender(RuntimeConfig.Gateway gateway) {
        this.gateway = gateway;
        signer = new HmacSigner(gateway.hmacSecret());
    }

    public synchronized void start() {
        if (running.compareAndSet(false, true)) {
            thread = Thread.ofPlatform().name("unimx-serverlink-stats").daemon(true).start(this::run);
        }
    }

    public void submit(UnsignedSnapshot snapshot) {
        latest.set(snapshot);
        available.release();
    }

    private void run() {
        while (running.get()) {
            try {
                available.acquire();
                available.drainPermits();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                continue;
            }
            UnsignedSnapshot snapshot = latest.get();
            if (snapshot == null) {
                continue;
            }
            int retries = 0;
            while (running.get() && latest.get() == snapshot) {
                try {
                    if (sendOnce(snapshot)) {
                        latest.compareAndSet(snapshot, null);
                        break;
                    }
                } catch (IOException | RuntimeException exception) {
                    LOGGER.warn("Statistics upload failed: {}", safeReason(exception));
                }
                Duration delay = RetryPolicy.DEFAULT_DELAYS.get(
                    Math.min(retries++, RetryPolicy.DEFAULT_DELAYS.size() - 1));
                try {
                    if (available.tryAcquire(delay.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS)) {
                        available.release();
                        break;
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private boolean sendOnce(UnsignedSnapshot snapshot) throws IOException {
        byte[] unsigned = codec.signingBytes(snapshot);
        byte[] frame = codec.encode(SignedSnapshot.from(snapshot, signer.sign(unsigned)));
        SSLSocket current = TlsContexts.connectPinned(
            gateway.host(),
            gateway.port(),
            gateway.connectTimeout(),
            gateway.readTimeout(),
            gateway.pinnedSpkiSha256()
        );
        socket = current;
        try (current) {
            LengthPrefixedFrames.write(current.getOutputStream(), frame, gateway.maxFrameBytes());
            final Ack ack;
            try {
                ack = codec.decodeAck(
                    LengthPrefixedFrames.read(current.getInputStream(), gateway.maxFrameBytes()));
            } catch (RuntimeException exception) {
                throw new IOException("receiver returned malformed ACK", exception);
            }
            if (ack == null || ack.protocolVersion() != 1 || !"ack".equals(ack.type())
                || !snapshot.snapshotId().equals(ack.snapshotId()) || ack.status() == null) {
                throw new IOException("receiver returned a mismatched or malformed ACK");
            }
            return !ack.status().retryable();
        } finally {
            socket = null;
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
        SSLSocket current = socket;
        if (current != null) {
            try {
                current.close();
            } catch (IOException ignored) {
                // Best effort shutdown.
            }
        }
        available.release();
        Thread currentThread = thread;
        if (currentThread != null) {
            currentThread.interrupt();
            try {
                currentThread.join(5000);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
