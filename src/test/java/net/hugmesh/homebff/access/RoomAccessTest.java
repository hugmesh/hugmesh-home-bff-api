package net.hugmesh.homebff.access;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

class RoomAccessTest {

    @Test
    void aRoomGroupGrantsOnlyThatRoom() {
        RoomAccess a = RoomAccess.fromGroups(List.of("hugmesh/home--main-house--kitchen"));
        assertTrue(a.canUseRoom("main-house", "kitchen"));
        assertFalse(a.canUseRoom("main-house", "bedroom"));
        assertFalse(a.canUseRoom("annex", "kitchen"));
        assertFalse(a.canUseBuilding("main-house"));
    }

    @Test
    void aBuildingGroupGrantsEveryRoomOfThatBuildingOnly() {
        RoomAccess a = RoomAccess.fromGroups(List.of("home--main-house"));
        assertTrue(a.canUseRoom("main-house", "kitchen"));
        assertTrue(a.canUseRoom("main-house", "any-room-at-all"));
        assertTrue(a.canUseBuilding("main-house"));
        assertFalse(a.canUseRoom("annex", "kitchen"));
    }

    @Test
    void noGroupsMeansNoRooms() {
        assertFalse(RoomAccess.fromGroups(List.of()).canUseRoom("main-house", "kitchen"));
        assertFalse(RoomAccess.fromGroups(null).canUseRoom("main-house", "kitchen"));
        assertFalse(RoomAccess.none().canUseBuilding("main-house"));
    }

    @Test
    void unrelatedAndMalformedGroupsAreIgnoredNotErrors() {
        RoomAccess a = RoomAccess.fromGroups(Arrays.asList(
                "hugmesh/headscale", "home--", "home----kitchen", "home--Main--kitchen",
                "home--a--b--c", "home-main--kitchen", "hugmesh/home--x y--z", null, ""));
        assertTrue(a.buildings().isEmpty());
        assertTrue(a.rooms().isEmpty());
    }

    @Test
    void aSlugCannotBeSplitIntoAnotherRoom() {
        // "home--a-b--c" is room c of building "a-b", never room "b--c" of building "a".
        RoomAccess a = RoomAccess.fromGroups(List.of("home--a-b--c"));
        assertTrue(a.canUseRoom("a-b", "c"));
        assertFalse(a.canUseRoom("a", "b--c"));
        assertFalse(a.canUseRoom("a", "b"));
    }

    @Test
    void everythingSeesEveryRoom() {
        assertTrue(RoomAccess.everything().canUseRoom("any", "room"));
        assertTrue(RoomAccess.everything().unrestricted());
    }

    @Test
    void meListsHomeRolesAndGrantedRooms() {
        var me = HomeMeController.describe(
                List.of(new SimpleGrantedAuthority("ROLE_USER"), new SimpleGrantedAuthority("ROLE_HOME")),
                List.of("hugmesh/home--main-house--kitchen", "hugmesh/home--annex"));
        assertEquals(List.of("ROLE_HOME"), me.roles());
        assertFalse(me.allRooms());
        assertEquals(java.util.Set.of("annex"), me.buildings());
        assertEquals(java.util.Set.of("main-house/kitchen"), me.rooms());
    }

    @Test
    void anAdminSeesAllRoomsWithoutGroups() {
        var me = HomeMeController.describe(List.of(new SimpleGrantedAuthority("ROLE_ADMIN")), null);
        assertTrue(me.allRooms());
    }

    @Test
    void aNonListGroupsClaimGrantsNothing() {
        var me = HomeMeController.describe(List.of(new SimpleGrantedAuthority("ROLE_HOME")), "home--annex");
        assertTrue(me.buildings().isEmpty());
    }
}
