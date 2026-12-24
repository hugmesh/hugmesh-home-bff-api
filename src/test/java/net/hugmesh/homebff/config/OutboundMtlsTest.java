package net.hugmesh.homebff.config;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNotSame;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import reactor.netty.http.client.HttpClient;

class OutboundMtlsTest {

    @TempDir
    private Path dir;

    @BeforeEach
    void store() throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        try (var out = Files.newOutputStream(dir.resolve("store.p12"))) {
            store.store(out, "right".toCharArray());
        }
    }

    @Test
    void offLeavesTheClientAlone() {
        HttpClient client = HttpClient.create();
        assertSame(client, mtls(false, "none.p12", "").apply(client));
    }

    @Test
    void aMissingStoreOrAWrongPasswordStopsTheStart() {
        assertThrows(IllegalStateException.class, () -> mtls(true, "none.p12", "right").apply(HttpClient.create()));
        assertThrows(IllegalStateException.class, () -> mtls(true, "store.p12", "").apply(HttpClient.create()));
        assertThrows(IllegalStateException.class, () -> mtls(true, "store.p12", "wrong").apply(HttpClient.create()));
    }

    @Test
    void onChangesTheClient() throws Exception {
        // a trust store needs one certificate, so borrow one from the JVM's own list
        KeyStore jvm = KeyStore.getInstance(Path.of(System.getProperty("java.home"), "lib/security/cacerts").toFile(),
                "changeit".toCharArray());
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        store.setCertificateEntry("ca", jvm.getCertificate(jvm.aliases().nextElement()));
        try (var out = Files.newOutputStream(dir.resolve("full.p12"))) {
            store.store(out, "right".toCharArray());
        }
        HttpClient client = HttpClient.create();
        assertNotSame(client, mtls(true, "full.p12", "right").apply(client));
    }

    private OutboundMtls mtls(boolean enabled, String file, String password) {
        String path = dir.resolve(file).toString();
        return new OutboundMtls(enabled, path, password, path, password);
    }
}
