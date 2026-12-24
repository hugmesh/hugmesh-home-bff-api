package net.hugmesh.homebff.manage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;

import net.hugmesh.commons.web.ApiException;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

class AdminBffRoomAccessTest {

    private static final Jwt CALLER = Jwt.withTokenValue("the-callers-token").header("alg", "RS256").subject("s").build();

    private final List<ClientRequest> asked = new ArrayList<>();

    @Test
    void passesOnTheCallersTokenAndNamesTheRoom() {
        var admin = answering(204, "");
        admin.add(CALLER, "main-house", "kitchen", "bob").block();
        admin.remove(CALLER, "main-house", null, "a/b c").block();
        assertEquals("PUT /bff/home-access/main-house/rooms/kitchen/people/bob", line(0));
        assertEquals("DELETE /bff/home-access/main-house/people/a%2Fb%20c", line(1));
        assertEquals("Bearer the-callers-token", asked.get(0).headers().getFirst("Authorization"));
    }

    @Test
    void readsPeopleAndNames() {
        assertEquals(List.of(new Person("bob", "Bob T", true, false)),
                answering(200, "[{\"username\":\"bob\",\"displayName\":\"Bob T\",\"wholeBuilding\":true,\"homeRole\":false}]")
                        .people(CALLER, "main-house", "kitchen").block());
        assertEquals(List.of("bob"), answering(200, "[{\"username\":\"bob\"}]").search(CALLER, "b&o").block());
        assertEquals("GET /bff/home-access/people?q=b%26o", line(1));
    }

    @Test
    void aRefusalKeepsItsStatusAndSentence() {
        var e = refused(answering(404, "{\"error\":\"There is no account with this username.\"}"));
        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals("There is no account with this username.", e.getMessage());
    }

    @Test
    void anAdminBffWithoutThisApiIsNotReadAsNoSuchAccount() {
        var e = refused(answering(404, "{\"timestamp\":\"x\",\"path\":\"/bff/home-access\",\"status\":404,\"error\":\"Not Found\"}"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, e.status());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, refused(answering(500, "boom")).status());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, refused(answering(403, "")).status());
    }

    @Test
    void noAnswerIsA503() {
        var down = new AdminBffRoomAccess(WebClient.builder().baseUrl("http://admin.test")
                .exchangeFunction(r -> Mono.error(new java.net.ConnectException("refused"))).build(), JsonMapper.shared());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, refused(down).status());
    }

    private static ApiException refused(AdminBffRoomAccess admin) {
        return assertThrows(ApiException.class, () -> admin.add(CALLER, "main-house", "kitchen", "bob").block());
    }

    private String line(int i) {
        String url = asked.get(i).url().toString();
        return asked.get(i).method() + " " + url.substring("http://admin.test".length());
    }

    private AdminBffRoomAccess answering(int status, String body) {
        return new AdminBffRoomAccess(WebClient.builder().baseUrl("http://admin.test").exchangeFunction(r -> {
            asked.add(r);
            return Mono.just(ClientResponse.create(HttpStatus.valueOf(status))
                    .header("Content-Type", "application/json").body(body).build());
        }).build(), JsonMapper.shared());
    }
}
