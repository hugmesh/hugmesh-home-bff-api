package net.hugmesh.homebff.building;

/**
 * A building as this service stores it: what Home Assistant cannot hold.
 *
 * @param slug    the building's slug, the same one its rooms carry in their {@code building_<slug>}
 *                label and its people in their {@code home--<slug>} groups
 * @param name    the name people read, e.g. "Main house"
 * @param address the postal address, as typed (lines kept), or null when none is given
 */
public record BuildingRecord(String slug, String name, String address) { }
