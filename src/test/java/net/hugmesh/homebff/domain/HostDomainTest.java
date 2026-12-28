package net.hugmesh.homebff.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import net.hugmesh.commons.web.ApiException;
import net.hugmesh.homebff.support.MemorySettingStore;

class HostDomainTest {

    private final MemorySettingStore store = new MemorySettingStore();
    private final MutableClock clock = new MutableClock();

    // ── which addresses a domain covers ───────────────────────────────────

    @Test
    void aDomainCoversItselfAndEveryNameUnderIt() {
        for (String host : List.of("shop.example", "SHOP.example", "shop.example.", "shop.example:8443",
                "building.shop.example", "a.b.shop.example", "shop.example, gateway.internal")) {
            assertTrue(HostDomain.covers("shop.example", host), host);
        }
    }

    @Test
    void aDomainDoesNotCoverAnotherNameThatOnlyEndsLikeIt() {
        for (String host : List.of("blog.example", "notshop.example", "shop.example.evil.test", "example",
                "", "[::1]:443", "10.0.0.1")) {
            assertFalse(HostDomain.covers("shop.example", host), host);
        }
        assertFalse(HostDomain.covers("shop.example", null));
    }

    @Test
    void noDomainCoversEveryAddressEvenNone() {
        assertTrue(HostDomain.covers(null, "anything.example"));
        assertTrue(HostDomain.covers(null, ""));
        assertTrue(HostDomain.covers(null, null));
    }

    // ── the stored shape ──────────────────────────────────────────────────

    @Test
    void aNameIsTrimmedLowercasedAndLosesItsFinalDot() {
        assertEquals("shop.example", HostDomain.clean("  Shop.Example. "));
        assertNull(HostDomain.clean(null));
        assertNull(HostDomain.clean("   "));
    }

    @Test
    void anythingThatIsNotADomainNameIsA400() {
        for (String bad : List.of("shop", "https://shop.example", "shop.example:443", "shop.example/x",
                "shop_x.example", "-shop.example", "shop..example", "a".repeat(64) + ".example", "10 .example")) {
            var e = assertThrows(ApiException.class, () -> HostDomain.clean(bad), bad);
            assertEquals(HttpStatus.BAD_REQUEST, e.status());
        }
    }

    // ── where the choice comes from ───────────────────────────────────────

    @Test
    void withNoRowTheBuildsChoiceAppliesAndTheFirstStartStoresIt() {
        HostDomain d = new HostDomain(store, "Shop.Example", clock);
        assertEquals(Optional.of("shop.example"), d.current().block());
        assertTrue(d.seed().block());
        assertTrue(store.has(HostDomain.SETTING));
    }

    @Test
    void aLaterStartNeverOverwritesWhatASuperadminChose() {
        HostDomain first = new HostDomain(store, "shop.example", clock);
        first.seed().block();
        first.change("blog.example", "root").block();
        HostDomain restarted = new HostDomain(store, "shop.example", clock);
        assertFalse(restarted.seed().block());
        assertEquals(Optional.of("blog.example"), restarted.current().block());
    }

    @Test
    void everyDomainChosenOnPurposeStaysEveryDomainAfterARestart() {
        HostDomain first = new HostDomain(store, "shop.example", clock);
        first.seed().block();
        first.change("", "root").block();
        HostDomain restarted = new HostDomain(store, "shop.example", clock);
        restarted.seed().block();
        assertEquals(Optional.empty(), restarted.current().block());
    }

    @Test
    void noBuildValueAndNoRowIsEveryDomainAndStoresNothing() {
        HostDomain d = new HostDomain(store, "", clock);
        assertFalse(d.seed().block());
        assertFalse(store.has(HostDomain.SETTING));
        assertEquals(Optional.empty(), d.current().block());
    }

    @Test
    void aBuildValueThatIsNotADomainIsIgnoredNotStored() {
        HostDomain d = new HostDomain(store, "not a domain", clock);
        assertFalse(d.seed().block());
        assertEquals(Optional.empty(), d.current().block());
    }

    @Test
    void aBadChoiceIsA400AndChangesNothing() {
        HostDomain d = new HostDomain(store, "shop.example", clock);
        d.seed().block();
        var e = assertThrows(ApiException.class, () -> d.change("https://blog.example", "root").block());
        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertEquals(Optional.of("shop.example"), d.current().block());
    }

    // ── reading it ────────────────────────────────────────────────────────

    @Test
    void theRowIsReadAtMostOncePerIntervalAndAnotherReplicasChangeArrivesAfterIt() {
        store.put(HostDomain.SETTING, "shop.example");
        HostDomain d = new HostDomain(store, "", clock);
        assertTrue(d.allows("shop.example").block());
        assertTrue(d.allows("shop.example").block());
        assertEquals(1, store.reads.get());

        store.put(HostDomain.SETTING, "blog.example");        // another replica's write
        assertTrue(d.allows("shop.example").block(), "still the read from moments ago");
        clock.advance(HostDomain.TTL.plusSeconds(1));
        assertFalse(d.allows("shop.example").block());
        assertTrue(d.allows("blog.example").block());
    }

    @Test
    void theReplicaThatChangesItUsesTheNewValueAtOnce() {
        store.put(HostDomain.SETTING, "shop.example");
        HostDomain d = new HostDomain(store, "", clock);
        d.allows("shop.example").block();
        d.change("blog.example", "root").block();
        assertTrue(d.allows("blog.example").block());
        assertFalse(d.allows("shop.example").block());
    }

    @Test
    void anUnreadableSettingFailsClosedWithA503() {
        HostDomain d = new HostDomain(store, "", clock);
        store.failure = new IllegalStateException("database down");
        var e = assertThrows(ApiException.class, () -> d.allows("shop.example").block());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, e.status());
        assertFalse(e.getMessage().contains("database"));
    }

    static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-28T00:00:00Z");

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
