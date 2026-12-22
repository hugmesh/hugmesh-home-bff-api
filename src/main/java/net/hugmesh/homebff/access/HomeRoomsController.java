package net.hugmesh.homebff.access;

import java.util.Collection;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import net.hugmesh.homebff.assistant.HomeAssistantClient;
import net.hugmesh.homebff.assistant.Room;
import reactor.core.publisher.Mono;

/** The rooms the signed-in person may use, taken from Home Assistant and cut down by their access. */
@RestController
@RequestMapping("/bff/home")
public class HomeRoomsController {

    private final HomeAssistantClient assistant;
    private final String groupsClaim;

    public HomeRoomsController(HomeAssistantClient assistant,
                               @Value("${home.groups.claim:groups}") String groupsClaim) {
        this.assistant = assistant;
        this.groupsClaim = groupsClaim;
    }

    @GetMapping("/rooms")
    public Mono<List<Room>> rooms(Authentication auth, @AuthenticationPrincipal Jwt jwt) {
        RoomAccess access = HomeMeController.accessFor(auth.getAuthorities(), jwt.getClaim(groupsClaim));
        return assistant.rooms().map(all -> visible(all, access));
    }

    /**
     * Keeps the rooms this access allows. A room that has not been placed in a building yet has no
     * group a person could hold, so only a person who sees everything (ADMIN or SUPERADMIN) gets it.
     */
    static List<Room> visible(Collection<Room> all, RoomAccess access) {
        return all.stream()
                .filter(r -> access.unrestricted()
                        || (r.building() != null && access.canUseRoom(r.building(), r.slug())))
                .toList();
    }
}
