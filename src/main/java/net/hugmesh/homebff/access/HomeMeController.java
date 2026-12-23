package net.hugmesh.homebff.access;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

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

    private final CallerAccess callerAccess;

    public HomeMeController(CallerAccess callerAccess) {
        this.callerAccess = callerAccess;
    }

    /** The person's access: roles, whether they see everything, and the buildings and rooms granted, sorted. */
    public record MeDto(List<String> roles, boolean allRooms, Set<String> buildings, Set<String> rooms) {
        public MeDto {
            roles = List.copyOf(roles);
            buildings = Collections.unmodifiableSet(new TreeSet<>(buildings));
            rooms = Collections.unmodifiableSet(new TreeSet<>(rooms));
        }
    }

    @GetMapping("/me")
    public Mono<MeDto> me(Authentication auth, @AuthenticationPrincipal Jwt jwt) {
        return callerAccess.of(auth.getAuthorities(), jwt).map(access -> describe(auth.getAuthorities(), access));
    }

    /** Pure mapping, so it is tested without a web layer. */
    static MeDto describe(Collection<? extends GrantedAuthority> authorities, RoomAccess access) {
        Set<String> roles = new TreeSet<>();
        for (GrantedAuthority a : authorities) {
            String name = a.getAuthority();
            if (name.startsWith("ROLE_HOME")) {
                roles.add(name);
            }
        }
        return new MeDto(List.copyOf(roles), access.unrestricted(), access.buildings(), access.rooms());
    }
}
