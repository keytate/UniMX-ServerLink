package com.kningc.serverlink.security;

import com.kningc.serverlink.protocol.v2.Envelope;
import com.kningc.serverlink.protocol.v2.EnvelopeCodec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class HmacAuthenticator {
    private static final String ALGORITHM = "HmacSHA256";
    private final byte[] secret;
    private final EnvelopeCodec codec;

    public HmacAuthenticator(byte[] secret, EnvelopeCodec codec) {
        if (secret.length < 32) {
            throw new IllegalArgumentException("HMAC secret must contain at least 32 bytes");
        }
        this.secret = secret.clone();
        this.codec = codec;
    }

    public Envelope sign(Envelope envelope) {
        return envelope.withSignature(Base64.getEncoder().encodeToString(mac(codec.signingBytes(envelope))));
    }

    public boolean verify(Envelope envelope) {
        final byte[] supplied;
        try {
            supplied = Base64.getDecoder().decode(envelope.signature());
        } catch (IllegalArgumentException exception) {
            return false;
        }
        return MessageDigest.isEqual(mac(codec.signingBytes(envelope)), supplied);
    }

    private byte[] mac(byte[] value) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret, ALGORITHM));
            return mac.doFinal(value);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("JVM does not provide HmacSHA256", exception);
        }
    }
}
