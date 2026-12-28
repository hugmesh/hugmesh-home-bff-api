package net.hugmesh.homebff.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.r2dbc.test.autoconfigure.DataR2dbcTest;
import org.springframework.context.annotation.Import;

import net.hugmesh.commons.testsupport.PostgresTestSupport;
import net.hugmesh.homebff.support.TestDatabaseConfig;

/** The home_setting table over a real Postgres with the production changelog. */
@DataR2dbcTest
@Import({TestDatabaseConfig.class, DatabaseHomeSettingStore.class})
class DatabaseHomeSettingStoreTest extends PostgresTestSupport {

    private static final AtomicInteger SEQ = new AtomicInteger();

    @Autowired DatabaseHomeSettingStore store;

    private static String name() {
        return "s" + SEQ.incrementAndGet();
    }

    @Test
    void noRowReadsAsEmpty() {
        assertNull(store.read(name()).block());
    }

    @Test
    void saveWritesAndReplaces() {
        String n = name();
        store.save(n, "shop.example", "root").block();
        assertEquals("shop.example", store.read(n).block().value());
        store.save(n, "blog.example", "root").block();
        assertEquals("blog.example", store.read(n).block().value());
    }

    @Test
    void aRowWithNoValueIsKeptAndReadsAsNone() {
        String n = name();
        store.save(n, null, "root").block();
        var s = store.read(n).block();
        assertEquals(new HomeSettingStore.Setting(null), s);
    }

    @Test
    void saveIfAbsentWritesOnlyTheFirstTime() {
        String n = name();
        assertTrue(store.saveIfAbsent(n, "shop.example", "build").block());
        assertFalse(store.saveIfAbsent(n, "blog.example", "build").block());
        assertEquals("shop.example", store.read(n).block().value());
    }
}
