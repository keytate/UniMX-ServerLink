package com.kningc.serverlink.protocol.v1;

import java.security.GeneralSecurityException;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class HmacSigner {
    private static final String ALGORITHM = "HmacSHA256";
    private final byte[] secret;

    public HmacSigner(byte[] secret) {
        if (secret.length < 32) {
            throw new IllegalArgumentException("HMAC secret must contain at least 32 bytes");
        }
        this.secret = secret.clone();
    }

    public String sign(byte[] payload) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret, ALGORITHM));
            return Base64.getEncoder().encodeToString(mac.doFinal(payload));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("JVM does not provide HmacSHA256", exception);
        }
    }
}
