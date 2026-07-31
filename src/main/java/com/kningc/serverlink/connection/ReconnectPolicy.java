package com.kningc.serverlink.connection;

import java.time.Duration;
import java.util.List;
import java.util.random.RandomGenerator;

public final class ReconnectPolicy {
    public static final List<Duration> DEFAULT_DELAYS = List.of(
        Duration.ofSeconds(1),
        Duration.ofSeconds(2),
        Duration.ofSeconds(5),
        Duration.ofSeconds(10),
        Duration.ofSeconds(30),
        Duration.ofSeconds(60)
    );

    private final List<Duration> delays;
    private final double jitterFraction;
    private final RandomGenerator random;

    public ReconnectPolicy(List<Duration> delays, double jitterFraction, RandomGenerator random) {
        if (delays.isEmpty() || jitterFraction < 0 || jitterFraction > 1) {
            throw new IllegalArgumentException("invalid reconnect policy");
        }
        this.delays = List.copyOf(delays);
        this.jitterFraction = jitterFraction;
        this.random = random;
    }

    public Duration delay(int failedAttempts) {
        Duration base = delays.get(Math.min(Math.max(failedAttempts, 0), delays.size() - 1));
        double factor = 1 - jitterFraction + random.nextDouble() * jitterFraction * 2;
        return Duration.ofMillis(Math.max(1, Math.round(base.toMillis() * factor)));
    }

    public static ReconnectPolicy defaults() {
        return new ReconnectPolicy(DEFAULT_DELAYS, 0.2, RandomGenerator.getDefault());
    }
}
