package net.hugmesh.homebff.building;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;

import net.hugmesh.commons.web.ApiException;
import net.hugmesh.homebff.access.CallerAccess;
import net.hugmesh.homebff.access.RoomAccess;
import net.hugmesh.homebff.assistant.Room;
import net.hugmesh.homebff.building.HomeBuildingsController.BuildingChange;
import net.hugmesh.homebff.building.HomeBuildingsController.Places;
import reactor.core.publisher.Mono;

class HomeBuildingsControllerTest {

    private static final Room KITCHEN = new Room("kitchen", "Kitchen", "kitchen", "main-house", "ground", "Ground floor");
    private static final Room BATH = new Room("bath", "Bath", "bath", "main-house", "upstairs", "Upstairs");
    private static final Room HALL = new Room("hall", "Hall", "hall", "main-house", "ground", "Ground floor");
    private static final Room PORCH = new Room("porch", "Porch", "porch", "main-house", null, null);
    private static final Room GUEST = new Room("guest", "Guest room", "guest", "annex", null, null);
    private static final Room SHED = new Room("shed", "Shed", "shed", null, null, null);
    private static final List<Room> ALL = List.of(KITCHEN, BATH, HALL, PORCH, GUEST, SHED);
    private static final BuildingRecord MAIN = new BuildingRecord("main-house", "Main house", "1 Elm Street\nSpringfield");
    private static final BuildingRecord BARN = new BuildingRecord("barn", "Barn", null);
    private static final Jwt TOKEN = Jwt.withTokenValue("t").header("alg", "RS256").subject("s").build();

    // ── what a person sees ────────────────────────────────────────────────

    @Test
    void anAdministratorSeesEveryBuildingWithItsAddressFloorsAndTheUnassignedRooms() {
        Places p = HomeBuildingsController.places(ALL, List.of(MAIN, BARN), RoomAccess.everything());
        assertEquals(List.of("annex", "Barn", "Main house"), p.buildings().stream().map(HomeBuildingsController.BuildingView::name).toList());
        var main = p.buildings().get(2);
        assertEquals("1 Elm Street\nSpringfield", main.address());
        assertTrue(main.described());
        assertEquals(List.of("Ground floor", "Upstairs"), main.floors().stream().limit(2).map(HomeBuildingsController.FloorView::name).toList());
        assertEquals(List.of(HALL, KITCHEN), main.floors().get(0).rooms());
        assertEquals(List.of(BATH), main.floors().get(1).rooms());
        assertNull(main.floors().get(2).id(), "rooms on no floor come last");
        assertEquals(List.of(PORCH), main.floors().get(2).rooms());
        assertEquals(List.of(SHED), p.unassigned());
    }

    @Test
    void aBuildingNobodyHasDescribedYetIsShownByItsSlug() {
        var annex = HomeBuildingsController.places(ALL, List.of(), RoomAccess.everything()).buildings().get(0);
        assertEquals("annex", annex.name());
        assertNull(annex.address());
        assertFalse(annex.described());
    }

    @Test
    void aDescribedBuildingWithNoRoomsYetIsShownToAdministrators() {
        var p = HomeBuildingsController.places(List.of(), List.of(BARN), RoomAccess.everything());
        assertEquals(List.of("barn"), p.buildings().stream().map(HomeBuildingsController.BuildingView::slug).toList());
        assertEquals(List.of(), p.buildings().get(0).floors());
    }

    @Test
    void aSingleRoomShowsOnlyThatRoomInItsBuildingWithTheAddress() {
        var p = HomeBuildingsController.places(ALL, List.of(MAIN, BARN), RoomAccess.fromGroups(List.of("home--main-house--kitchen")));
        assertEquals(1, p.buildings().size());
        var main = p.buildings().get(0);
        assertEquals("1 Elm Street\nSpringfield", main.address());
        assertEquals(1, main.floors().size());
        assertEquals(List.of(KITCHEN), main.floors().get(0).rooms());
        assertEquals(List.of(), p.unassigned(), "a room with no building has no group, so only administrators see it");
    }

    @Test
    void aManagerSeesTheirBuildingEvenBeforeItsRoomsAreLabelled() {
        var p = HomeBuildingsController.places(ALL, List.of(MAIN, BARN), RoomAccess.fromGroups(List.of("home--barn")));
        assertEquals(List.of("barn"), p.buildings().stream().map(HomeBuildingsController.BuildingView::slug).toList());
    }

    @Test
    void someoneWithNoRoomsSeesNothing() {
        var p = HomeBuildingsController.places(ALL, List.of(MAIN, BARN), RoomAccess.none());
        assertEquals(List.of(), p.buildings());
        assertEquals(List.of(), p.unassigned());
    }

    // ── naming a building and giving its address ──────────────────────────

    @Test
    void aNameAndAddressAreTrimmedAndAnEmptyAddressIsNone() {
        assertEquals(new BuildingRecord("main-house", "Main house", "1 Elm Street\nSpringfield"),
                HomeBuildingsController.checked("main-house", new BuildingChange("  Main house ", "1 Elm Street\r\nSpringfield\n")));
        assertNull(HomeBuildingsController.checked("barn", new BuildingChange("Barn", "   ")).address());
        assertNull(HomeBuildingsController.checked("barn", new BuildingChange("Barn", null)).address());
    }

    @Test
    void aBadSlugNameOrAddressIsA400() {
        for (String slug : List.of("Main", "main--house", "-x", "a_b", "x".repeat(64))) {
            assertEquals(HttpStatus.BAD_REQUEST, badRequest(slug, new BuildingChange("A", null)), slug);
        }
        assertEquals(HttpStatus.BAD_REQUEST, badRequest("a", new BuildingChange(" ", null)));
        assertEquals(HttpStatus.BAD_REQUEST, badRequest("a", null));
        assertEquals(HttpStatus.BAD_REQUEST, badRequest("a", new BuildingChange("x".repeat(256), null)));
        assertEquals(HttpStatus.BAD_REQUEST, badRequest("a", new BuildingChange("A", "x".repeat(1025))));
    }

    @Test
    void aManagerDescribesTheirOwnBuildingOnly() {
        var store = new MemoryStore();
        var c = controller(RoomAccess.fromGroups(List.of("home--main-house", "home--annex--guest")), store);
        c.describe("main-house", new BuildingChange("Main house", "1 Elm Street"), auth(), TOKEN).block();
        assertEquals(new BuildingRecord("main-house", "Main house", "1 Elm Street"), store.rows.get("main-house"));
        refused(HttpStatus.FORBIDDEN, c.describe("annex", new BuildingChange("Annex", null), auth(), TOKEN));
        assertFalse(store.rows.containsKey("annex"));
    }

    @Test
    void anAdministratorCanDescribeABuildingBeforeAnyRoomIsLabelledForIt() {
        var store = new MemoryStore();
        controller(RoomAccess.everything(), store).describe("barn", new BuildingChange("Barn", null), auth(), TOKEN).block();
        assertEquals(BARN, store.rows.get("barn"));
    }

    @Test
    void savingAgainChangesTheNameAndAddress() {
        var store = new MemoryStore();
        var c = controller(RoomAccess.everything(), store);
        c.describe("barn", new BuildingChange("Barn", null), auth(), TOKEN).block();
        c.describe("barn", new BuildingChange("Red barn", "Farm lane 2"), auth(), TOKEN).block();
        assertEquals(new BuildingRecord("barn", "Red barn", "Farm lane 2"), store.rows.get("barn"));
        assertEquals(1, store.rows.size());
    }

    @Test
    void onlyAnAdministratorRemovesABuilding() {
        var store = new MemoryStore();
        store.rows.put("main-house", MAIN);
        refused(HttpStatus.FORBIDDEN, controller(RoomAccess.fromGroups(List.of("home--main-house")), store)
                .forget("main-house", auth(), TOKEN));
        assertTrue(store.rows.containsKey("main-house"));
        assertEquals(HttpStatus.NO_CONTENT, controller(RoomAccess.everything(), store)
                .forget("main-house", auth(), TOKEN).block().getStatusCode());
        assertFalse(store.rows.containsKey("main-house"));
        refused(HttpStatus.NOT_FOUND, controller(RoomAccess.everything(), store).forget("main-house", auth(), TOKEN));
    }

    @Test
    void theListJoinsHomeAssistantsRoomsWithTheStoredAddresses() {
        var store = new MemoryStore();
        store.rows.put("main-house", MAIN);
        Places p = controller(RoomAccess.fromGroups(List.of("home--main-house")), store).buildings(auth(), TOKEN).block();
        assertEquals("Main house", p.buildings().get(0).name());
        assertEquals(List.of("default"), store.domains.stream().distinct().toList());
    }

    private static HttpStatus badRequest(String slug, BuildingChange change) {
        return assertThrows(ApiException.class, () -> HomeBuildingsController.checked(slug, change)).status();
    }

    private static HomeBuildingsController controller(RoomAccess access, BuildingStore store) {
        CallerAccess caller = mock(CallerAccess.class);
        when(caller.of(any(), any())).thenReturn(Mono.just(access));
        return new HomeBuildingsController(() -> Mono.just(ALL), caller, store, "default");
    }

    private static TestingAuthenticationToken auth() {
        return new TestingAuthenticationToken("mia", null);
    }

    private static void refused(HttpStatus status, Mono<?> call) {
        assertEquals(status, assertThrows(ApiException.class, call::block).status());
    }

    /** The store in memory, recording which domain each call was for. */
    private static final class MemoryStore implements BuildingStore {
        final Map<String, BuildingRecord> rows = new TreeMap<>();
        final List<String> domains = new ArrayList<>();

        @Override
        public Mono<List<BuildingRecord>> all(String domain) {
            domains.add(domain);
            return Mono.fromSupplier(() -> List.copyOf(rows.values()));
        }

        @Override
        public Mono<BuildingRecord> save(String domain, BuildingRecord building) {
            domains.add(domain);
            return Mono.fromSupplier(() -> {
                rows.put(building.slug(), building);
                return building;
            });
        }

        @Override
        public Mono<Boolean> delete(String domain, String slug) {
            domains.add(domain);
            return Mono.fromSupplier(() -> rows.remove(slug) != null);
        }
    }
}
