package net.hugmesh.homebff.manage;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import net.hugmesh.commons.web.ApiException;
import net.hugmesh.homebff.access.CallerAccess;
import net.hugmesh.homebff.access.RoomAccess;
import net.hugmesh.homebff.assistant.HomeAssistantClient;
import net.hugmesh.homebff.assistant.Room;
import reactor.core.publisher.Mono;

/**
 * The room screen: who may use which room. A building manager sees the buildings they look after
 * and can put people in and out of single rooms; an administrator sees every building and can also
 * hand out a whole one. Both rules are checked here and again in the admin BFF.
 */
@RestController
@RequestMapping("/bff/home/manager")
public class HomeManageController {

    private final HomeAssistantClient assistant;
    private final CallerAccess callerAccess;
    private final RoomAccessAdmin admin;

    public HomeManageController(HomeAssistantClient assistant, CallerAccess callerAccess, RoomAccessAdmin admin) {
        this.assistant = assistant;
        this.callerAccess = callerAccess;
        this.admin = admin;
    }

    /** A building with its rooms, both sorted by name. */
    public record Building(String slug, List<Room> rooms) {
        public Building {
            rooms = List.copyOf(rooms);
        }
    }

    /**
     * What the caller may manage.
     *
     * @param canGrantBuilding whether they may also hand out a whole building
     * @param unplaced rooms with no building yet, which nobody can be put into; administrators only
     */
    public record Managed(List<Building> buildings, List<Room> unplaced, boolean canGrantBuilding) {
        public Managed {
            buildings = List.copyOf(buildings);
            unplaced = List.copyOf(unplaced);
        }
    }

    @GetMapping("/buildings")
    public Mono<Managed> buildings(Authentication auth, @AuthenticationPrincipal Jwt jwt) {
        return callerAccess.of(auth.getAuthorities(), jwt)
                .flatMap(access -> assistant.rooms().map(rooms -> managed(rooms, access)));
    }

    @GetMapping("/people")
    public Mono<List<String>> search(@RequestParam(name = "q", defaultValue = "") String q,
                                     @AuthenticationPrincipal Jwt jwt) {
        return admin.search(jwt, q);
    }

    @GetMapping("/buildings/{building}/people")
    public Mono<List<Person>> buildingPeople(@PathVariable String building, Authentication auth,
                                             @AuthenticationPrincipal Jwt jwt) {
        return looksAfter(auth, jwt, building).then(Mono.defer(() -> admin.people(jwt, building, null)));
    }

    @GetMapping("/buildings/{building}/rooms/{room}/people")
    public Mono<List<Person>> roomPeople(@PathVariable String building, @PathVariable String room,
                                         Authentication auth, @AuthenticationPrincipal Jwt jwt) {
        return looksAfter(auth, jwt, building).then(Mono.defer(() -> admin.people(jwt, building, room)));
    }

    @PutMapping("/buildings/{building}/people/{username}")
    public Mono<ResponseEntity<Void>> addToBuilding(@PathVariable String building, @PathVariable String username,
                                                    Authentication auth, @AuthenticationPrincipal Jwt jwt) {
        return looksAfter(auth, jwt, building).then(Mono.defer(() -> exists(building, null)))
                .then(Mono.defer(() -> admin.add(jwt, building, null, username))).then(done());
    }

    @PutMapping("/buildings/{building}/rooms/{room}/people/{username}")
    public Mono<ResponseEntity<Void>> addToRoom(@PathVariable String building, @PathVariable String room,
                                                @PathVariable String username, Authentication auth,
                                                @AuthenticationPrincipal Jwt jwt) {
        return looksAfter(auth, jwt, building).then(Mono.defer(() -> exists(building, room)))
                .then(Mono.defer(() -> admin.add(jwt, building, room, username))).then(done());
    }

    /** Taking access away works for a room or building that is gone from Home Assistant, too. */
    @DeleteMapping("/buildings/{building}/people/{username}")
    public Mono<ResponseEntity<Void>> removeFromBuilding(@PathVariable String building, @PathVariable String username,
                                                         Authentication auth, @AuthenticationPrincipal Jwt jwt) {
        return looksAfter(auth, jwt, building)
                .then(Mono.defer(() -> admin.remove(jwt, building, null, username))).then(done());
    }

    @DeleteMapping("/buildings/{building}/rooms/{room}/people/{username}")
    public Mono<ResponseEntity<Void>> removeFromRoom(@PathVariable String building, @PathVariable String room,
                                                     @PathVariable String username, Authentication auth,
                                                     @AuthenticationPrincipal Jwt jwt) {
        return looksAfter(auth, jwt, building)
                .then(Mono.defer(() -> admin.remove(jwt, building, room, username))).then(done());
    }

    /** Groups the rooms the caller manages by building; a single-room grant manages nothing. */
    static Managed managed(List<Room> rooms, RoomAccess access) {
        Map<String, List<Room>> byBuilding = rooms.stream()
                .filter(r -> r.building() != null && access.canUseBuilding(r.building()))
                .sorted(Comparator.comparing(Room::name, String.CASE_INSENSITIVE_ORDER))
                .collect(Collectors.groupingBy(Room::building, TreeMap::new, Collectors.toList()));
        List<Building> buildings = byBuilding.entrySet().stream()
                .map(e -> new Building(e.getKey(), e.getValue())).toList();
        List<Room> unplaced = access.unrestricted()
                ? rooms.stream().filter(r -> r.building() == null).toList() : List.of();
        return new Managed(buildings, unplaced, access.unrestricted());
    }

    private Mono<Void> looksAfter(Authentication auth, Jwt jwt, String building) {
        return callerAccess.of(auth.getAuthorities(), jwt).flatMap(access -> access.canUseBuilding(building)
                ? Mono.empty() : Mono.error(ApiException.forbidden("You do not look after this building.")));
    }

    /** A grant for a room Home Assistant does not have would be a typing mistake nobody sees. */
    private Mono<Void> exists(String building, String room) {
        return assistant.rooms().flatMap(rooms -> rooms.stream().anyMatch(r -> Objects.equals(r.building(), building)
                        && (room == null || room.equals(r.slug())))
                ? Mono.empty() : Mono.error(ApiException.notFound("Home Assistant has no such room.")));
    }

    private static Mono<ResponseEntity<Void>> done() {
        return Mono.fromSupplier(() -> ResponseEntity.noContent().build());
    }
}
