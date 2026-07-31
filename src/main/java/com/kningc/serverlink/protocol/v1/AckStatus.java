package com.kningc.serverlink.protocol.v1;

public enum AckStatus {
    accepted(false),
    duplicate(false),
    stale(false),
    unauthorized(false),
    invalid_payload(false),
    server_error(true);

    private final boolean retryable;

    AckStatus(boolean retryable) {
        this.retryable = retryable;
    }

    public boolean retryable() {
        return retryable;
    }
}
