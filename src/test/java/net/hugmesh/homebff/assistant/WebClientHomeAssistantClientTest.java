package net.hugmesh.homebff.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

class WebClientHomeAssistantClientTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private WebClientHomeAssistantClient clientAnswering(String body, AtomicReference<ClientRequest> seen) {
        WebClient wc = WebClient.builder()
                .baseUrl("http://ha.test")
                .defaultHeader("Authorization", "Bearer test-token")
                .exchangeFunction(req -> {
                    seen.set(req);
                    return Mono.just(ClientResponse.create(HttpStatus.OK)
                            .header("Content-Type", "text/plain").body(body).build());
                })
                .build();
        return new WebClientHomeAssistantClient(wc, mapper);
    }

    @Test
    void parsesAreasLabelsAndFloors() {
        var c = clientAnswering("", new AtomicReference<>());
        List<Room> rooms = c.parse("[{\"id\":\"living_room\",\"name\":\"Living room\",\"floor\":\"ground\","
                + "\"labels\":[\"building_main_house\",\"cozy\"]},"
                + "{\"id\":\"shed\",\"name\":\"Shed\",\"floor\":null,\"labels\":[]}]");
        assertEquals(2, rooms.size());
        Room lr = rooms.get(0);
        assertEquals("living_room", lr.id());
        assertEquals("living-room", lr.slug());
        assertEquals("main-house", lr.building());
        assertEquals("ground", lr.floor());
        assertNull(rooms.get(1).building());
        assertNull(rooms.get(1).floor());
    }

    @Test
    void skipsEntriesWithoutAnIdAndIgnoresAnEmptyBuildingLabel() {
        var c = clientAnswering("", new AtomicReference<>());
        List<Room> rooms = c.parse("[{\"name\":\"no id\"},{\"id\":\"hall\",\"labels\":[\"building_\"]}]");
        assertEquals(1, rooms.size());
        assertEquals("hall", rooms.get(0).name());
        assertNull(rooms.get(0).building());
    }

    @Test
    void anUnreadableAnswerFailsWithoutEchoingIt() {
        var c = clientAnswering("", new AtomicReference<>());
        var e = assertThrows(IllegalStateException.class, () -> c.parse("<html>not json: secret-ish</html>"));
        assertTrue(!e.getMessage().contains("secret-ish"));
    }

    @Test
    void postsTheTemplateWithTheBearerToken() {
        var seen = new AtomicReference<ClientRequest>();
        var c = clientAnswering("[{\"id\":\"hall\",\"name\":\"Hall\",\"labels\":[\"building_a\"]}]", seen);
        List<Room> rooms = c.rooms().block();
        assertEquals("a", rooms.get(0).building());
        assertEquals("POST", seen.get().method().name());
        assertEquals("http://ha.test/api/template", seen.get().url().toString());
        assertEquals("Bearer test-token", seen.get().headers().getFirst("Authorization"));
    }
}
