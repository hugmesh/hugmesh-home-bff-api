package net.hugmesh.homebff.assistant;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import net.hugmesh.commons.web.ApiException;
import reactor.core.publisher.Mono;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads rooms from Home Assistant's REST API.
 *
 * <p>Home Assistant's REST API has no endpoint for areas, floors or labels (they are WebSocket
 * only), so this renders them with the template endpoint ({@code POST /api/template}), which
 * answers the rendered text. The template produces one JSON array, parsed here. That endpoint
 * is admin-only, so the token must belong to a Home Assistant administrator.
 *
 * <p>The token is a long-lived Home Assistant token given by reference from a cluster secret.
 * It is set once on the client and never appears in a message, a log or an exception.
 */
public class WebClientHomeAssistantClient implements HomeAssistantClient {

    /**
     * One JSON array: id, name, floor, floor name and labels of every area. The floor comes from
     * asking each floor for its areas: Home Assistant's {@code floor_id()} takes an area's name but
     * answers nothing for its id, and by name a floor called the same as the room would win. The
     * floor's name is asked of the floor itself ({@code floor_name(<floor id>)}).
     */
    static final String TEMPLATE = "{% set ns = namespace(a=[], floor={}, fname={}) %}"
            + "{% for f in floors() %}{% for id in floor_areas(f) %}"
            + "{% set ns.floor = dict(ns.floor, **{id: f}) %}"
            + "{% set ns.fname = dict(ns.fname, **{id: floor_name(f)}) %}"
            + "{% endfor %}{% endfor %}"
            + "{% for id in areas() %}"
            + "{% set ns.a = ns.a + [{'id': id, 'name': area_name(id), "
            + "'floor': ns.floor.get(id), 'floorName': ns.fname.get(id), 'labels': labels(id)}] %}"
            + "{% endfor %}{{ ns.a | tojson }}";

    private static final Logger log = LoggerFactory.getLogger(WebClientHomeAssistantClient.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String BUILDING_LABEL_PREFIX = "building_";

    private final WebClient client;
    private final JsonMapper mapper;
    private final Duration timeout;

    public WebClientHomeAssistantClient(WebClient client, JsonMapper mapper) {
        this(client, mapper, TIMEOUT);
    }

    WebClientHomeAssistantClient(WebClient client, JsonMapper mapper, Duration timeout) {
        this.client = client;
        this.mapper = mapper;
        this.timeout = timeout;
    }

    @Override
    public Mono<List<Room>> rooms() {
        return client.post()
                .uri("/api/template")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("template", TEMPLATE))
                .retrieve()
                .bodyToMono(String.class)
                .timeout(timeout)
                .map(this::parse)
                .onErrorMap(WebClientHomeAssistantClient::explain);
    }

    /**
     * Home Assistant failing is not a fault of this service: say which of the two it was, 502 for
     * an answer that is no use and 503 for no answer. Its own error text stays out of the reply.
     */
    private static ApiException explain(Throwable e) {
        if (e instanceof WebClientResponseException r) {
            log.warn("Home Assistant answered HTTP {} when asked for its rooms", r.getStatusCode().value());
            return ApiException.badGateway("Home Assistant refused the request (HTTP "
                    + r.getStatusCode().value() + ").");
        }
        if (e instanceof IllegalStateException) {
            log.warn("Home Assistant's list of rooms could not be read");
            return ApiException.badGateway("Home Assistant gave an answer that could not be read.");
        }
        log.warn("Home Assistant could not be reached: {}", e.getClass().getSimpleName());
        return ApiException.serviceUnavailable("Home Assistant is not answering.");
    }

    /** Parses the rendered JSON array. Package-private so it is tested without a server. */
    List<Room> parse(String json) {
        List<Map<String, Object>> raw;
        try {
            raw = mapper.readValue(json, new TypeReference<>() { });
        } catch (Exception e) {
            throw new IllegalStateException("unreadable answer from Home Assistant");
        }
        List<Room> out = new ArrayList<>();
        for (Map<String, Object> a : raw) {
            String id = text(a.get("id"));
            if (id == null) {
                continue;
            }
            String name = text(a.get("name"));
            String floor = text(a.get("floor"));
            String floorName = floor == null ? null : text(a.get("floorName"));
            out.add(new Room(id, name == null ? id : name, slug(id), building(a.get("labels")),
                    floor, floorName == null ? floor : floorName));
        }
        return List.copyOf(out);
    }

    /** {@code living_room} becomes {@code living-room}, the form used in Casdoor group names. */
    static String slug(String areaId) {
        return areaId.toLowerCase(java.util.Locale.ROOT).replace('_', '-');
    }

    /**
     * The one building label, or null. Home Assistant keeps labels in a set, so with two building
     * labels "the first" would change between restarts and so would who sees the room: such a
     * room counts as not placed until the extra label is removed.
     */
    private static String building(Object labels) {
        String found = null;
        if (labels instanceof List<?> l) {
            for (Object o : l) {
                if (o instanceof String s && s.startsWith(BUILDING_LABEL_PREFIX)
                        && s.length() > BUILDING_LABEL_PREFIX.length()) {
                    if (found != null) {
                        return null;
                    }
                    found = slug(s.substring(BUILDING_LABEL_PREFIX.length()));
                }
            }
        }
        return found;
    }

    private static String text(Object o) {
        return o instanceof String s && !s.isBlank() ? s : null;
    }
}
