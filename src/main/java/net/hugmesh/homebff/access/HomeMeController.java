package net.hugmesh.homebff.access;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.core.Authentication;

import reactor.core.publisher.Mono;

/** What the signed-in person may do in the building app: their roles and their rooms. */
@RestController
@RequestMapping("/bff/home")
public class HomeMeController {

    private final String groupsClaim;

    public HomeMeController(@Value("${home.groups.claim:groups}") String groupsClaim) {
        this.groupsClaim = groupsClaim;
    }

    /** The person's access: roles, whether they see everything, and the buildings and rooms granted. */
    public record MeDto(List<String> roles, boolean allRooms, Set<String> buildings, Set<String> rooms) { }

    @GetMapping("/me")
    public Mono<MeDto> me(Authentication auth, @AuthenticationPrincipal Jwt jwt) {
        return Mono.just(describe(auth.getAuthorities(), jwt.getClaim(groupsClaim)));
    }

    /** Pure mapping, so it is tested without a web layer. */
    static MeDto describe(Collection<? extends GrantedAuthority> authorities, Object groupsClaim) {
        Set<String> roles = new TreeSet<>();
        for (GrantedAuthority a : authorities) {
            String name = a.getAuthority();
            if (name.startsWith("ROLE_HOME")) {
                roles.add(name);
            }
        }
        RoomAccess access = accessFor(authorities, groupsClaim);
        return new MeDto(List.copyOf(roles), access.unrestricted(),
                new TreeSet<>(access.buildings()), new TreeSet<>(access.rooms()));
    }

    /** ADMIN and SUPERADMIN see every room of their domain; everyone else, only their groups. */
    static RoomAccess accessFor(Collection<? extends GrantedAuthority> authorities, Object groupsClaim) {
        boolean all = authorities.stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(n -> n.equals("ROLE_ADMIN") || n.equals("ROLE_SUPERADMIN"));
        return all ? RoomAccess.everything() : RoomAccess.fromGroups(asStrings(groupsClaim));
    }

    private static List<String> asStrings(Object claim) {
        if (claim instanceof Collection<?> c) {
            return c.stream().filter(String.class::isInstance).map(String.class::cast).toList();
        }
        return List.of();
    }
}
