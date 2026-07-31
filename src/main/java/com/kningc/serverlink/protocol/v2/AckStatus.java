package com.kningc.serverlink.protocol.v2;

public enum AckStatus {
    accepted(false),
    duplicate(false),
    expired(false),
    rejected(false),
    busy(true),
    server_error(true);

    private final boolean retryable;

    AckStatus(boolean retryable) {
        this.retryable = retryable;
    }

    public boolean retryable() {
        return retryable;
    }
}
