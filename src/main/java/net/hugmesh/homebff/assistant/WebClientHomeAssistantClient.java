package net.hugmesh.homebff.assistant;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/**
 * Reads rooms from Home Assistant's REST API.
 *
 * <p>Home Assistant's REST API has no endpoint for areas, floors or labels (they are WebSocket
 * only), so this renders them with the template endpoint ({@code POST /api/template}), which
 * answers the rendered text. The template produces one JSON array, parsed here.
 *
 * <p>The token is a long-lived Home Assistant token given by reference from a cluster secret.
 * It is set once on the client and never appears in a message, a log or an exception.
 */
public class WebClientHomeAssistantClient implements HomeAssistantClient {

    /** One JSON array: id, name, floor and the building label of every area. */
    static final String TEMPLATE = "{% set ns = namespace(a=[]) %}"
            + "{% for id in areas() %}"
            + "{% set ns.a = ns.a + [{'id': id, 'name': area_name(id), "
            + "'floor': floor_id(id), 'labels': area_labels(id)}] %}"
            + "{% endfor %}{{ ns.a | tojson }}";

    private static final String BUILDING_LABEL_PREFIX = "building_";

    private final WebClient client;
    private final ObjectMapper mapper;

    public WebClientHomeAssistantClient(WebClient client, ObjectMapper mapper) {
        this.client = client;
        this.mapper = mapper;
    }

    @Override
    public Mono<List<Room>> rooms() {
        return client.post()
                .uri("/api/template")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("template", TEMPLATE))
                .retrieve()
                .bodyToMono(String.class)
                .map(this::parse);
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
            out.add(new Room(id, name == null ? id : name, slug(id), building(a.get("labels")),
                    text(a.get("floor"))));
        }
        return List.copyOf(out);
    }

    /** {@code living_room} becomes {@code living-room}, the form used in Casdoor group names. */
    static String slug(String areaId) {
        return areaId.toLowerCase(java.util.Locale.ROOT).replace('_', '-');
    }

    private static String building(Object labels) {
        if (labels instanceof List<?> l) {
            for (Object o : l) {
                if (o instanceof String s && s.startsWith(BUILDING_LABEL_PREFIX)
                        && s.length() > BUILDING_LABEL_PREFIX.length()) {
                    return slug(s.substring(BUILDING_LABEL_PREFIX.length()));
                }
            }
        }
        return null;
    }

    private static String text(Object o) {
        return o instanceof String s && !s.isBlank() ? s : null;
    }
}
