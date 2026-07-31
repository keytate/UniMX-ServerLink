package com.kningc.serverlink.connection;

import com.kningc.serverlink.protocol.v2.Ack;
import com.kningc.serverlink.protocol.v2.Envelope;

public interface InboundMessageHandler {
    Ack handle(Envelope envelope);
}
