package com.kningc.serverlink.security;

import java.net.Socket;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Base64;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.X509ExtendedTrustManager;

public final class SpkiPinningTrustManager extends X509ExtendedTrustManager {
    private final X509ExtendedTrustManager delegate;
    private final byte[] expectedPin;

    public SpkiPinningTrustManager(X509ExtendedTrustManager delegate, String pin) {
        this.delegate = delegate;
        if (pin == null || !pin.startsWith("sha256/")) {
            throw new IllegalArgumentException("SPKI pin must use sha256/<base64>");
        }
        try {
            expectedPin = Base64.getDecoder().decode(pin.substring("sha256/".length()));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("SPKI pin is not valid base64", exception);
        }
        if (expectedPin.length != 32) {
            throw new IllegalArgumentException("SPKI SHA-256 pin must contain 32 bytes");
        }
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket)
        throws CertificateException {
        delegate.checkServerTrusted(chain, authType, socket);
        checkPin(chain);
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine)
        throws CertificateException {
        delegate.checkServerTrusted(chain, authType, engine);
        checkPin(chain);
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
        delegate.checkServerTrusted(chain, authType);
        checkPin(chain);
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket)
        throws CertificateException {
        delegate.checkClientTrusted(chain, authType, socket);
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine)
        throws CertificateException {
        delegate.checkClientTrusted(chain, authType, engine);
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
        delegate.checkClientTrusted(chain, authType);
    }

    @Override
    public X509Certificate[] getAcceptedIssuers() {
        return delegate.getAcceptedIssuers();
    }

    private void checkPin(X509Certificate[] chain) throws CertificateException {
        if (chain == null || chain.length == 0) {
            throw new CertificateException("server did not provide a certificate");
        }
        try {
            byte[] actual = MessageDigest.getInstance("SHA-256")
                .digest(chain[0].getPublicKey().getEncoded());
            if (!MessageDigest.isEqual(expectedPin, actual)) {
                throw new CertificateException("receiver certificate SPKI pin does not match");
            }
        } catch (CertificateException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new CertificateException("could not calculate receiver SPKI pin", exception);
        }
    }
}
