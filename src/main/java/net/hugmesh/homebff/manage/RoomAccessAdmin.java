package net.hugmesh.homebff.manage;

import java.util.List;

import org.springframework.security.oauth2.jwt.Jwt;

import reactor.core.publisher.Mono;

/**
 * Changes who may use a room. The groups are written by the admin BFF, which holds the Casdoor
 * credential; every call carries the CALLER'S token and the admin BFF checks it again, so this
 * service cannot do more than the person using it. A null room means the whole building.
 */
public interface RoomAccessAdmin {

    Mono<List<Person>> people(Jwt caller, String building, String room);

    Mono<Void> add(Jwt caller, String building, String room, String username);

    Mono<Void> remove(Jwt caller, String building, String room, String username);

    /** Usernames that contain the typed text. */
    Mono<List<String>> search(Jwt caller, String text);
}
