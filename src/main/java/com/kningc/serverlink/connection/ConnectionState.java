package com.kningc.serverlink.connection;

public enum ConnectionState {
    STOPPED,
    CONNECTING,
    AUTHENTICATING,
    READY,
    BACKING_OFF,
    CLOSING
}
