package net.hugmesh.homebff.access;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.hugmesh.homebff.assistant.Room;

class HomeRoomsControllerTest {

    private static final Room KITCHEN = new Room("kitchen", "Kitchen", "kitchen", "main-house", null);
    private static final Room BEDROOM = new Room("bedroom", "Bedroom", "bedroom", "main-house", null);
    private static final Room GUEST = new Room("guest", "Guest room", "guest", "annex", null);
    private static final Room SHED = new Room("shed", "Shed", "shed", null, null);
    private static final List<Room> ALL = List.of(KITCHEN, BEDROOM, GUEST, SHED);

    @Test
    void aRoomGrantShowsOnlyThatRoom() {
        var access = RoomAccess.fromGroups(List.of("hugmesh/home--main-house--kitchen"));
        assertEquals(List.of(KITCHEN), HomeRoomsController.visible(ALL, access));
    }

    @Test
    void aBuildingGrantShowsEveryRoomOfThatBuilding() {
        var access = RoomAccess.fromGroups(List.of("home--main-house"));
        assertEquals(List.of(KITCHEN, BEDROOM), HomeRoomsController.visible(ALL, access));
    }

    @Test
    void aRoomWithNoBuildingIsHiddenFromEveryoneButAdmins() {
        assertEquals(List.of(), HomeRoomsController.visible(List.of(SHED), RoomAccess.fromGroups(List.of("home--main-house"))));
        assertEquals(List.of(SHED), HomeRoomsController.visible(List.of(SHED), RoomAccess.everything()));
    }

    @Test
    void noGroupsShowNothingAndEverythingShowsAll() {
        assertEquals(List.of(), HomeRoomsController.visible(ALL, RoomAccess.none()));
        assertEquals(ALL, HomeRoomsController.visible(ALL, RoomAccess.everything()));
    }
}
