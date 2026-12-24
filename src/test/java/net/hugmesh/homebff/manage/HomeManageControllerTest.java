package net.hugmesh.homebff.manage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;

import net.hugmesh.commons.web.ApiException;
import net.hugmesh.homebff.access.CallerAccess;
import net.hugmesh.homebff.access.RoomAccess;
import net.hugmesh.homebff.assistant.Room;
import reactor.core.publisher.Mono;

class HomeManageControllerTest {

    private static final Room KITCHEN = new Room("kitchen", "Kitchen", "kitchen", "main-house", "Ground");
    private static final Room BATH = new Room("bath", "Bath", "bath", "main-house", "Ground");
    private static final Room GUEST = new Room("guest", "Guest room", "guest", "annex", null);
    private static final Room SHED = new Room("shed", "Shed", "shed", null, null);
    private static final List<Room> ALL = List.of(KITCHEN, BATH, GUEST, SHED);
    private static final Jwt TOKEN = Jwt.withTokenValue("t").header("alg", "RS256").subject("s").build();

    private final List<String> asked = new ArrayList<>();

    @Test
    void aManagerSeesTheirBuildingsOnly() {
        var managed = HomeManageController.managed(ALL, RoomAccess.fromGroups(List.of("home--main-house")));
        assertEquals(List.of(new HomeManageController.Building("main-house", List.of(BATH, KITCHEN))), managed.buildings());
        assertEquals(List.of(), managed.unplaced());
        assertFalse(managed.canGrantBuilding());
    }

    @Test
    void aSingleRoomGrantManagesNothing() {
        var managed = HomeManageController.managed(ALL, RoomAccess.fromGroups(List.of("home--main-house--kitchen")));
        assertEquals(List.of(), managed.buildings());
    }

    @Test
    void anAdministratorSeesEveryBuildingAndTheRoomsWithout() {
        var managed = HomeManageController.managed(ALL, RoomAccess.everything());
        assertEquals(List.of("annex", "main-house"),
                managed.buildings().stream().map(HomeManageController.Building::slug).toList());
        assertEquals(List.of(SHED), managed.unplaced());
        assertTrue(managed.canGrantBuilding());
    }

    @Test
    void changesReachTheAdminBffForTheirOwnBuilding() {
        var controller = controller(RoomAccess.fromGroups(List.of("home--main-house")));
        controller.addToRoom("main-house", "kitchen", "bob", auth(), TOKEN).block();
        controller.removeFromRoom("main-house", "kitchen", "bob", auth(), TOKEN).block();
        assertEquals(List.of("add main-house kitchen bob", "remove main-house kitchen bob"), asked);
    }

    @Test
    void nothingIsAskedForAnotherBuilding() {
        var controller = controller(RoomAccess.fromGroups(List.of("home--main-house", "home--annex--guest")));
        refused(HttpStatus.FORBIDDEN, controller.addToRoom("annex", "guest", "bob", auth(), TOKEN));
        refused(HttpStatus.FORBIDDEN, controller.removeFromRoom("annex", "guest", "bob", auth(), TOKEN));
        refused(HttpStatus.FORBIDDEN, controller.addToBuilding("annex", "bob", auth(), TOKEN));
        refused(HttpStatus.FORBIDDEN, controller.removeFromBuilding("annex", "bob", auth(), TOKEN));
        refused(HttpStatus.FORBIDDEN, controller.roomPeople("annex", "guest", auth(), TOKEN));
        refused(HttpStatus.FORBIDDEN, controller.buildingPeople("annex", auth(), TOKEN));
        assertEquals(List.of(), asked);
    }

    @Test
    void aRoomThatDoesNotExistCannotBeGivenButCanBeTaken() {
        var controller = controller(RoomAccess.everything());
        refused(HttpStatus.NOT_FOUND, controller.addToRoom("main-house", "guest", "bob", auth(), TOKEN));
        refused(HttpStatus.NOT_FOUND, controller.addToBuilding("no-house", "bob", auth(), TOKEN));
        controller.removeFromRoom("main-house", "old-room", "bob", auth(), TOKEN).block();
        controller.addToBuilding("annex", "bob", auth(), TOKEN).block();
        assertEquals(List.of("remove main-house old-room bob", "add annex null bob"), asked);
    }

    private HomeManageController controller(RoomAccess access) {
        CallerAccess caller = mock(CallerAccess.class);
        when(caller.of(any(), any())).thenReturn(Mono.just(access));
        return new HomeManageController(() -> Mono.just(ALL), caller, new Recorder());
    }

    private static TestingAuthenticationToken auth() {
        return new TestingAuthenticationToken("mia", null);
    }

    private static void refused(HttpStatus status, Mono<?> call) {
        assertEquals(status, assertThrows(ApiException.class, call::block).status());
    }

    private final class Recorder implements RoomAccessAdmin {
        @Override
        public Mono<List<Person>> people(Jwt caller, String building, String room) {
            asked.add("people " + building + " " + room);
            return Mono.just(List.of());
        }

        @Override
        public Mono<Void> add(Jwt caller, String building, String room, String username) {
            asked.add("add " + building + " " + room + " " + username);
            return Mono.empty();
        }

        @Override
        public Mono<Void> remove(Jwt caller, String building, String room, String username) {
            asked.add("remove " + building + " " + room + " " + username);
            return Mono.empty();
        }

        @Override
        public Mono<List<String>> search(Jwt caller, String text) {
            return Mono.just(List.of());
        }
    }
}
