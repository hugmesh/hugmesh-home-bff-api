package net.hugmesh.homebff.assistant;

/**
 * A room as the building app sees it: a Home Assistant area, placed in a building by a label.
 *
 * @param id       Home Assistant's area id, e.g. {@code living_room}
 * @param name     the name people read, e.g. "Living room"
 * @param slug     the access slug: the area id with underscores turned into hyphens, the form
 *                 used in Casdoor group names ({@code living-room})
 * @param building the building's slug, from the area's {@code building_<slug>} label, or null
 *                 when the room has not been placed in exactly one building
 * @param floor    Home Assistant's floor id, or null
 */
public record Room(String id, String name, String slug, String building, String floor) { }
