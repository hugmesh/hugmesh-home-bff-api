package net.hugmesh.homebff.manage;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;

import net.hugmesh.commons.web.ApiException;
import net.hugmesh.homebff.config.OutboundMtls;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** {@link RoomAccessAdmin} over the admin BFF's {@code /bff/home-access/**}. */
@Component
class AdminBffRoomAccess implements RoomAccessAdmin {

    private static final Logger log = LoggerFactory.getLogger(AdminBffRoomAccess.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(20);   // several Casdoor calls behind one of ours
    private static final String BUILDING = "/bff/home-access/{building}/people";
    private static final String ROOM = "/bff/home-access/{building}/rooms/{room}/people";

    private final WebClient client;
    private final JsonMapper mapper;

    @Autowired
    AdminBffRoomAccess(OutboundMtls mtls, JsonMapper mapper, @Value("${home.admin-bff.base-url}") String baseUrl) {
        this(WebClient.builder().baseUrl(baseUrl)
                .clientConnector(new ReactorClientHttpConnector(mtls.apply(HttpClient.create()))).build(), mapper);
    }

    AdminBffRoomAccess(WebClient client, JsonMapper mapper) {
        this.client = client;
        this.mapper = mapper;
    }

    @Override
    public Mono<List<Person>> people(Jwt caller, String building, String room) {
        return (room == null ? call(HttpMethod.GET, caller, BUILDING, building)
                : call(HttpMethod.GET, caller, ROOM, building, room))
                .map(json -> List.of(mapper.readValue(json, Person[].class)))
                .onErrorMap(tools.jackson.core.JacksonException.class, AdminBffRoomAccess::unavailable);
    }

    @Override
    public Mono<Void> add(Jwt caller, String building, String room, String username) {
        return change(HttpMethod.PUT, caller, building, room, username);
    }

    @Override
    public Mono<Void> remove(Jwt caller, String building, String room, String username) {
        return change(HttpMethod.DELETE, caller, building, room, username);
    }

    @Override
    public Mono<List<String>> search(Jwt caller, String text) {
        return call(HttpMethod.GET, caller, "/bff/home-access/people?q={text}", text).map(json -> {
            List<String> names = new ArrayList<>();
            mapper.readTree(json).forEach(row -> names.add(row.path("username").asString()));
            return names;
        });
    }

    private Mono<Void> change(HttpMethod method, Jwt caller, String building, String room, String username) {
        return (room == null ? call(method, caller, BUILDING + "/{username}", building, username)
                : call(method, caller, ROOM + "/{username}", building, room, username)).then();
    }

    private Mono<String> call(HttpMethod method, Jwt caller, String uri, Object... variables) {
        return client.method(method).uri(uri, variables)
                .headers(h -> h.setBearerAuth(caller.getTokenValue()))
                .exchangeToMono(this::read)
                .timeout(TIMEOUT)
                .onErrorMap(e -> !(e instanceof ApiException), AdminBffRoomAccess::unavailable);
    }

    /**
     * Refusals a person can act on keep their status and sentence; anything else is a 503. An admin
     * BFF without this API answers 404 with no sentence, which must not read as "no such account".
     */
    private Mono<String> read(ClientResponse response) {
        int status = response.statusCode().value();
        Mono<String> body = response.bodyToMono(String.class).defaultIfEmpty("");
        if (response.statusCode().is2xxSuccessful()) {
            return body;
        }
        return body.flatMap(text -> Mono.error(REFUSALS.contains(status) && !sentence(text).isEmpty()
                ? new ApiException(HttpStatus.valueOf(status), sentence(text))
                : unavailable(new IllegalStateException("HTTP " + status))));
    }

    private static final List<Integer> REFUSALS = List.of(400, 403, 404, 409, 503);

    private String sentence(String body) {
        try {
            JsonNode node = mapper.readTree(body);
            // Spring's own error page has an "error" too ("Not Found"), and always a "path"
            return node.has("path") ? "" : node.path("error").asString("");
        } catch (tools.jackson.core.JacksonException e) {
            return "";
        }
    }

    private static ApiException unavailable(Throwable e) {
        log.warn("The admin BFF did not answer a room access call: {}", e instanceof IllegalStateException
                ? e.getMessage() : e.getClass().getSimpleName());
        return ApiException.serviceUnavailable("Room access cannot be changed right now.");
    }
}
