package net.hugmesh.homebff.access;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Which rooms a signed-in person may use, decided from their Casdoor groups.
 *
 * <p>A room is the group {@code home--<building>--<room>}; a whole building is the group
 * {@code home--<building>}. Names use lowercase letters, digits and single hyphens inside a
 * slug, with a double hyphen between parts, so a slug can never be mistaken for a separator.
 * Casdoor reports a group as {@code owner/name}; the owner is ignored. A group that does not
 * match is ignored, never an error: nobody can widen their access by inventing a name, because
 * only groups an administrator put them in are on their Casdoor account.
 *
 * <p>Immutable. {@link #unrestricted()} is for ADMIN and SUPERADMIN, who see every room of
 * their domain; it is decided by the caller from the token's roles, not from groups.
 */
public final class RoomAccess {

    private static final String PREFIX = "home--";
    private static final Pattern SLUG = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");

    private final boolean unrestricted;
    private final Set<String> buildings;
    private final Set<String> rooms;

    private RoomAccess(boolean unrestricted, Set<String> buildings, Set<String> rooms) {
        this.unrestricted = unrestricted;
        this.buildings = Collections.unmodifiableSet(buildings);
        this.rooms = Collections.unmodifiableSet(rooms);
    }

    /** Access for a person who may see every room (ADMIN or SUPERADMIN). */
    public static RoomAccess everything() {
        return new RoomAccess(true, Set.of(), Set.of());
    }

    /** Access for nobody: no groups, so no rooms. */
    public static RoomAccess none() {
        return new RoomAccess(false, Set.of(), Set.of());
    }

    /** Builds the access from Casdoor group names ({@code owner/name} or {@code name}). */
    public static RoomAccess fromGroups(Collection<String> groups) {
        Set<String> whole = new LinkedHashSet<>();
        Set<String> single = new LinkedHashSet<>();
        if (groups != null) {
            for (String raw : groups) {
                if (raw == null) {
                    continue;
                }
                String name = raw.substring(raw.lastIndexOf('/') + 1);
                if (!name.startsWith(PREFIX)) {
                    continue;
                }
                String[] parts = name.substring(PREFIX.length()).split("--", -1);
                if (parts.length == 1 && SLUG.matcher(parts[0]).matches()) {
                    whole.add(parts[0]);
                } else if (parts.length == 2 && SLUG.matcher(parts[0]).matches()
                        && SLUG.matcher(parts[1]).matches()) {
                    single.add(parts[0] + "/" + parts[1]);
                }
            }
        }
        return new RoomAccess(false, whole, single);
    }

    public boolean unrestricted() {
        return unrestricted;
    }

    /** True if the person may use every room of this building. */
    public boolean canUseBuilding(String building) {
        return unrestricted || buildings.contains(building);
    }

    /** True if the person may use this one room (their own grant, or the whole building). */
    public boolean canUseRoom(String building, String room) {
        return unrestricted || buildings.contains(building) || rooms.contains(building + "/" + room);
    }

    /** Buildings granted whole. Empty for {@link #everything()}, which needs no list. */
    public Set<String> buildings() {
        return buildings;
    }

    /** Single rooms granted, as {@code building/room}. */
    public Set<String> rooms() {
        return rooms;
    }
}
