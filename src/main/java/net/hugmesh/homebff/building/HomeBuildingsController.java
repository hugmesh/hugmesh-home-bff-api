package net.hugmesh.homebff.building;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import net.hugmesh.commons.web.ApiException;
import net.hugmesh.homebff.access.CallerAccess;
import net.hugmesh.homebff.access.RoomAccess;
import net.hugmesh.homebff.assistant.HomeAssistantClient;
import net.hugmesh.homebff.assistant.Room;
import reactor.core.publisher.Mono;

/**
 * Buildings, their postal addresses, and the floors and rooms in them.
 *
 * <p>Rooms and floors are Home Assistant's areas and floors; a room is in a building through its
 * one {@code building_<slug>} label, so a room, and later every device and camera in it, belongs
 * to exactly one building. Home Assistant has no buildings or addresses, so the name and address
 * are kept here, in the {@code building} table.
 *
 * <ul>
 *   <li>{@code GET /bff/home/buildings}: what the caller may use, building by building, floor by
 *       floor, with the rooms that have no building yet under {@code unassigned} (administrators
 *       only, because no group could give such a room to anyone else).</li>
 *   <li>{@code PUT /bff/home/manager/buildings/{building}}: name a building and give its address.
 *       A manager may do this for the buildings they look after; an administrator for any,
 *       including one whose rooms are not labelled in Home Assistant yet.</li>
 *   <li>{@code DELETE /bff/home/admin/buildings/{building}}: forget a building's name and address.
 *       Its rooms keep their label and its people keep their groups.</li>
 * </ul>
 */
@RestController
@RequestMapping("/bff/home")
public class HomeBuildingsController {

    static final int NAME_MAX = 255;
    static final int ADDRESS_MAX = 1024;
    static final int SLUG_MAX = 63;
    private static final Pattern SLUG = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");
    private static final Comparator<String> BY_TEXT =
            Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER);

    private final HomeAssistantClient assistant;
    private final CallerAccess callerAccess;
    private final BuildingStore store;
    private final String domain;

    public HomeBuildingsController(HomeAssistantClient assistant, CallerAccess callerAccess, BuildingStore store,
                                   @Value("${home.domain:default}") String domain) {
        this.assistant = assistant;
        this.callerAccess = callerAccess;
        this.store = store;
        this.domain = domain;
    }

    /** A floor and its rooms, sorted by name. {@code id} and {@code name} are null for rooms on no floor. */
    public record FloorView(String id, String name, List<Room> rooms) {
        public FloorView {
            rooms = List.copyOf(rooms);
        }
    }

    /**
     * A building and its floors.
     *
     * @param described false when Home Assistant has rooms labelled for it but nobody has named it
     *                  or given its address here yet; its name is then its slug
     */
    public record BuildingView(String slug, String name, String address, boolean described, List<FloorView> floors) {
        public BuildingView {
            floors = List.copyOf(floors);
        }
    }

    /** The buildings the caller may use, and the rooms that are in no building yet. */
    public record Places(List<BuildingView> buildings, List<Room> unassigned) {
        public Places {
            buildings = List.copyOf(buildings);
            unassigned = List.copyOf(unassigned);
        }
    }

    /** A building's name and postal address, as typed. */
    public record BuildingChange(String name, String address) { }

    @GetMapping("/buildings")
    public Mono<Places> buildings(Authentication auth, @AuthenticationPrincipal Jwt jwt) {
        return callerAccess.of(auth.getAuthorities(), jwt).flatMap(access -> Mono.zip(assistant.rooms(), store.all(domain))
                .map(t -> places(t.getT1(), t.getT2(), access)));
    }

    @PutMapping("/manager/buildings/{building}")
    public Mono<BuildingRecord> describe(@PathVariable String building, @RequestBody(required = false) BuildingChange change,
                                         Authentication auth, @AuthenticationPrincipal Jwt jwt) {
        BuildingRecord wanted;
        try {
            wanted = checked(building, change);
        } catch (ApiException e) {
            return Mono.error(e);
        }
        return callerAccess.of(auth.getAuthorities(), jwt)
                .flatMap(access -> access.canUseBuilding(building) ? store.save(domain, wanted)
                        : Mono.error(ApiException.forbidden("You do not look after this building.")));
    }

    @DeleteMapping("/admin/buildings/{building}")
    public Mono<ResponseEntity<Void>> forget(@PathVariable String building, Authentication auth,
                                             @AuthenticationPrincipal Jwt jwt) {
        return callerAccess.of(auth.getAuthorities(), jwt)
                .flatMap(access -> access.unrestricted() ? store.delete(domain, building)
                        : Mono.error(ApiException.forbidden("Only an administrator can remove a building.")))
                .flatMap(found -> found ? Mono.just(ResponseEntity.noContent().<Void>build())
                        : Mono.error(ApiException.notFound("This building has no name or address to remove.")));
    }

    /**
     * Groups the rooms the caller may use by building and floor. A building is shown when the
     * caller can use a room in it, or holds the whole building (so a manager sees a building
     * they were given before its rooms are labelled); an administrator sees every one.
     */
    static Places places(Collection<Room> rooms, Collection<BuildingRecord> described, RoomAccess access) {
        List<Room> visible = rooms.stream()
                .filter(r -> access.unrestricted()
                        || (r.building() != null && access.canUseRoom(r.building(), r.slug())))
                .toList();
        Map<String, BuildingRecord> bySlug = new LinkedHashMap<>();
        described.forEach(b -> bySlug.put(b.slug(), b));
        Set<String> slugs = new TreeSet<>();
        visible.stream().map(Room::building).filter(Objects::nonNull).forEach(slugs::add);
        bySlug.keySet().stream().filter(access::canUseBuilding).forEach(slugs::add);

        List<BuildingView> buildings = new ArrayList<>();
        for (String slug : slugs) {
            BuildingRecord record = bySlug.get(slug);
            List<Room> inside = visible.stream().filter(r -> slug.equals(r.building())).toList();
            buildings.add(new BuildingView(slug, record == null ? slug : record.name(),
                    record == null ? null : record.address(), record != null, floors(inside)));
        }
        buildings.sort(Comparator.comparing(BuildingView::name, BY_TEXT).thenComparing(BuildingView::slug));
        List<Room> unassigned = visible.stream().filter(r -> r.building() == null).sorted(byName()).toList();
        return new Places(buildings, unassigned);
    }

    /** Floors sorted by name, rooms on no floor last. */
    private static List<FloorView> floors(List<Room> rooms) {
        Map<String, List<Room>> byFloor = new LinkedHashMap<>();
        rooms.stream().sorted(byName()).forEach(r -> byFloor.computeIfAbsent(r.floor(), k -> new ArrayList<>()).add(r));
        List<FloorView> floors = new ArrayList<>();
        byFloor.forEach((id, inside) -> floors.add(new FloorView(id, id == null ? null : inside.get(0).floorName(), inside)));
        floors.sort(Comparator.comparing((FloorView f) -> f.id() == null)
                .thenComparing(FloorView::name, BY_TEXT)
                .thenComparing(FloorView::id, BY_TEXT));
        return floors;
    }

    private static Comparator<Room> byName() {
        return Comparator.comparing(Room::name, String.CASE_INSENSITIVE_ORDER).thenComparing(Room::id);
    }

    /** The building to save, or a 400 that says what to fix. */
    static BuildingRecord checked(String slug, BuildingChange change) {
        if (slug == null || slug.length() > SLUG_MAX || !SLUG.matcher(slug).matches()) {
            throw ApiException.badRequest("A building's short name uses lowercase letters, digits and single hyphens, "
                    + "up to " + SLUG_MAX + " characters.");
        }
        String name = change == null || change.name() == null ? "" : change.name().strip();
        if (name.isEmpty()) {
            throw ApiException.badRequest("Give the building a name.");
        }
        if (name.length() > NAME_MAX) {
            throw ApiException.badRequest("A building's name can be up to " + NAME_MAX + " characters.");
        }
        String address = change.address() == null ? "" : change.address().replace("\r\n", "\n").strip();
        if (address.length() > ADDRESS_MAX) {
            throw ApiException.badRequest("An address can be up to " + ADDRESS_MAX + " characters.");
        }
        return new BuildingRecord(slug.toLowerCase(Locale.ROOT), name, address.isEmpty() ? null : address);
    }
}
