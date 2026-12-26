package net.hugmesh.homebff.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import net.hugmesh.commons.web.ApiException;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

class WebClientHomeAssistantClientTest {

    private final JsonMapper mapper = new JsonMapper();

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
    void readsTheFloorsNameAndFallsBackToItsIdWithoutOne() {
        var c = clientAnswering("", new AtomicReference<>());
        List<Room> rooms = c.parse("[{\"id\":\"hall\",\"floor\":\"ground\",\"floorName\":\"Ground floor\"},"
                + "{\"id\":\"attic\",\"floor\":\"top\",\"floorName\":null},"
                + "{\"id\":\"shed\",\"floor\":null,\"floorName\":\"stray\"}]");
        assertEquals("Ground floor", rooms.get(0).floorName());
        assertEquals("top", rooms.get(1).floorName());
        assertNull(rooms.get(2).floorName());
    }

    @Test
    void theTemplateAsksEachFloorForItsName() {
        assertTrue(WebClientHomeAssistantClient.TEMPLATE.contains("floor_name(f)"));
        assertTrue(WebClientHomeAssistantClient.TEMPLATE.contains("'floorName'"));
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

    @Test
    void theTemplateCallsOnlyFunctionsHomeAssistantHas() {
        // Home Assistant answers 400 to an unknown function, and a stubbed answer cannot show
        // that. These are in its template extensions (areas, floors, labels); namespace is Jinja's.
        Set<String> known = Set.of("namespace", "dict", "areas", "area_name", "floors", "floor_areas", "floor_name",
                "labels", "get");
        Set<String> called = Pattern.compile("([a-z_]+)\\(")
                .matcher(WebClientHomeAssistantClient.TEMPLATE).results()
                .map(m -> m.group(1)).collect(Collectors.toSet());
        assertEquals(known, called);
    }

    @Test
    void aRoomLabelledForTwoBuildingsBelongsToNeither() {
        var c = clientAnswering("", new AtomicReference<>());
        assertNull(c.parse("[{\"id\":\"hall\",\"labels\":[\"building_a\",\"building_b\"]}]").get(0).building());
    }

    @Test
    void aRefusalIsA502WithoutHomeAssistantsText() {
        var e = failure(Mono.just(ClientResponse.create(HttpStatus.UNAUTHORIZED).body("secret-ish").build()));
        assertEquals(HttpStatus.BAD_GATEWAY, e.status());
        assertTrue(e.getMessage().contains("401") && !e.getMessage().contains("secret-ish"));
    }

    @Test
    void anUnreadableAnswerIsA502() {
        assertEquals(HttpStatus.BAD_GATEWAY,
                failure(Mono.just(ClientResponse.create(HttpStatus.OK).body("not json").build())).status());
    }

    @Test
    void noConnectionAndNoAnswerInTimeAreA503() {
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                failure(Mono.error(new java.net.ConnectException("refused"))).status());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, failure(Mono.never(), Duration.ofMillis(200)).status());
    }

    /** A long limit: only the test of the limit itself may run into it, however slow the machine. */
    private ApiException failure(Mono<ClientResponse> answer) {
        return failure(answer, Duration.ofSeconds(30));
    }

    private ApiException failure(Mono<ClientResponse> answer, Duration timeout) {
        WebClient wc = WebClient.builder().baseUrl("http://ha.test").exchangeFunction(req -> answer).build();
        var c = new WebClientHomeAssistantClient(wc, mapper, timeout);
        return assertThrows(ApiException.class, () -> c.rooms().block(Duration.ofSeconds(5)));
    }

    /** Home Assistant 2026.12 answers null for {@code floor_id(<area id>)}, so every room lost its floor. */
    @Test
    void asksEachFloorForItsRoomsInsteadOfLookingAFloorUpByRoomId() {
        assertTrue(WebClientHomeAssistantClient.TEMPLATE.contains("floor_areas("));
        assertTrue(!WebClientHomeAssistantClient.TEMPLATE.contains("floor_id("));
    }
}
