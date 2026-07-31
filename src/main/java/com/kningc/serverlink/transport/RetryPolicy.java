package com.kningc.serverlink.transport;

import java.time.Duration;
import java.util.List;

public final class RetryPolicy {
    public static final List<Duration> DEFAULT_DELAYS = List.of(
        Duration.ofSeconds(5),
        Duration.ofSeconds(15),
        Duration.ofSeconds(30),
        Duration.ofSeconds(60)
    );

    private RetryPolicy() {
    }
}
