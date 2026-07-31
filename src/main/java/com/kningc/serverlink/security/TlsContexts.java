package com.kningc.serverlink.security;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509ExtendedTrustManager;

public final class TlsContexts {
    private TlsContexts() {
    }

    public static SSLSocket connectPinned(
        String host,
        int port,
        Duration connectTimeout,
        Duration readTimeout,
        String pin
    ) throws IOException {
        Socket transport = new Socket();
        try {
            transport.connect(
                new InetSocketAddress(host, port),
                Math.toIntExact(connectTimeout.toMillis())
            );
            SSLSocket socket = (SSLSocket) pinnedSystemContext(pin)
                .getSocketFactory()
                .createSocket(transport, host, port, true);
            socket.setSoTimeout(Math.toIntExact(readTimeout.toMillis()));
            socket.setEnabledProtocols(new String[] {"TLSv1.3", "TLSv1.2"});
            SSLParameters parameters = socket.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            // This Gateway has one certificate and does not use virtual hosts.
            // Omitting SNI avoids a Java 21 ClientHello reset observed on the
            // current cloud route; peerHost still drives strict hostname checks.
            parameters.setServerNames(List.of());
            socket.setSSLParameters(parameters);
            socket.startHandshake();
            return socket;
        } catch (IOException | RuntimeException exception) {
            try {
                transport.close();
            } catch (IOException ignored) {
                // Preserve the connection failure.
            }
            throw exception;
        }
    }

    public static SSLContext pinnedSystemContext(String pin) {
        try {
            TrustManagerFactory factory = TrustManagerFactory.getInstance(
                TrustManagerFactory.getDefaultAlgorithm());
            factory.init((KeyStore) null);
            X509ExtendedTrustManager system = Arrays.stream(factory.getTrustManagers())
                .filter(X509ExtendedTrustManager.class::isInstance)
                .map(X509ExtendedTrustManager.class::cast)
                .findFirst()
                .orElseThrow(() -> new GeneralSecurityException("no system X509 trust manager"));
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, new javax.net.ssl.TrustManager[] {
                new SpkiPinningTrustManager(system, pin)
            }, null);
            return context;
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("could not initialize TLS context", exception);
        }
    }
}
