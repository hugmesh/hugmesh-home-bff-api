package net.hugmesh.homebff.manage;

/**
 * Someone who may use a room.
 *
 * @param username      their username
 * @param displayName   the name to show
 * @param wholeBuilding true when they hold the whole building, not only this room
 * @param homeRole      false when no role of theirs opens the home app yet, so the grant has no effect
 */
public record Person(String username, String displayName, boolean wholeBuilding, boolean homeRole) {
}
