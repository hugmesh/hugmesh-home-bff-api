package net.hugmesh.homebff.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.TrustManagerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;
import reactor.netty.http.client.HttpClient;

/**
 * This service's own certificate on calls to other HugMesh services, which refuse a caller without
 * one. It is the certificate the server side already uses, in the stores the pod builds at start.
 *
 * <p>Off unless {@code hugmesh.mtls.client.enabled} is true (local runs use plain HTTP). When it is
 * on and a store cannot be opened, the service does not start: a silent fallback would show up only
 * as a refused connection later.
 */
@Component
public class OutboundMtls {

    private final boolean enabled;
    private final String keyStore;
    private final String keyStorePassword;
    private final String trustStore;
    private final String trustStorePassword;

    public OutboundMtls(@Value("${hugmesh.mtls.client.enabled:false}") boolean enabled,
                        @Value("${hugmesh.mtls.client.key-store}") String keyStore,
                        @Value("${hugmesh.mtls.client.key-store-password:}") String keyStorePassword,
                        @Value("${hugmesh.mtls.client.trust-store}") String trustStore,
                        @Value("${hugmesh.mtls.client.trust-store-password:}") String trustStorePassword) {
        this.enabled = enabled;
        this.keyStore = keyStore;
        this.keyStorePassword = keyStorePassword;
        this.trustStore = trustStore;
        this.trustStorePassword = trustStorePassword;
    }

    /** The client with this service's certificate, trusting only the cluster's CA; unchanged when off. */
    public HttpClient apply(HttpClient client) {
        if (!enabled) {
            return client;
        }
        SslContext context = context();
        return client.secure(spec -> spec.sslContext(context));
    }

    private SslContext context() {
        try {
            KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keys.init(load(keyStore, keyStorePassword), keyStorePassword.toCharArray());
            TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(load(trustStore, trustStorePassword));
            return SslContextBuilder.forClient().keyManager(keys).trustManager(trust).build();
        } catch (GeneralSecurityException | IOException e) {
            throw new IllegalStateException("The certificate stores for calls to other services cannot be opened: "
                    + keyStore + ", " + trustStore, e);
        }
    }

    private static KeyStore load(String file, String password) throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(Path.of(file))) {
            store.load(in, password.toCharArray());
        }
        return store;
    }
}
