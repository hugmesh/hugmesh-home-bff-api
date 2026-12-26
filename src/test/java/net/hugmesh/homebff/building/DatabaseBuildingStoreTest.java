package net.hugmesh.homebff.building;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.r2dbc.test.autoconfigure.DataR2dbcTest;
import org.springframework.context.annotation.Import;

import net.hugmesh.commons.testsupport.PostgresTestSupport;
import net.hugmesh.homebff.support.TestDatabaseConfig;
import reactor.core.publisher.Flux;

/** The building table over a real Postgres with the production changelog. */
@DataR2dbcTest
@Import({TestDatabaseConfig.class, DatabaseBuildingStore.class})
class DatabaseBuildingStoreTest extends PostgresTestSupport {

    /** A domain per test, so rows from the other tests in this class never count. */
    private static final AtomicInteger SEQ = new AtomicInteger();

    @Autowired DatabaseBuildingStore store;

    private static String domain() {
        return "d" + SEQ.incrementAndGet();
    }

    @Test
    void savesReadsBackAndChangesInPlace() {
        String d = domain();
        store.save(d, new BuildingRecord("main-house", "Main house", "1 Elm Street\nSpringfield")).block();
        store.save(d, new BuildingRecord("barn", "Barn", null)).block();
        assertEquals(List.of(new BuildingRecord("barn", "Barn", null),
                new BuildingRecord("main-house", "Main house", "1 Elm Street\nSpringfield")), store.all(d).block());

        BuildingRecord changed = store.save(d, new BuildingRecord("barn", "Red barn", "Farm lane 2")).block();
        assertEquals(new BuildingRecord("barn", "Red barn", "Farm lane 2"), changed);
        assertEquals(2, store.all(d).block().size());
    }

    @Test
    void anAddressCanBeTakenAwayAgain() {
        String d = domain();
        store.save(d, new BuildingRecord("barn", "Barn", "Farm lane 2")).block();
        store.save(d, new BuildingRecord("barn", "Barn", null)).block();
        assertEquals(List.of(new BuildingRecord("barn", "Barn", null)), store.all(d).block());
    }

    @Test
    void eachDomainHasItsOwnBuildings() {
        String a = domain();
        String b = domain();
        store.save(a, new BuildingRecord("main-house", "A's house", null)).block();
        store.save(b, new BuildingRecord("main-house", "B's house", null)).block();
        assertEquals("A's house", store.all(a).block().get(0).name());
        assertEquals("B's house", store.all(b).block().get(0).name());
        assertTrue(store.delete(a, "main-house").block());
        assertEquals(List.of(), store.all(a).block());
        assertEquals(1, store.all(b).block().size());
    }

    @Test
    void deletingWhatIsNotThereSaysSo() {
        assertFalse(store.delete(domain(), "nothing").block());
    }

    @Test
    void twoSavesAtOnceLeaveOneRow() {
        String d = domain();
        Flux.range(0, 8)
                .flatMap(i -> store.save(d, new BuildingRecord("barn", "Barn " + i, null)))
                .blockLast();
        assertEquals(1, store.all(d).block().size());
    }
}
