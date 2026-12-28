package net.hugmesh.homebff.access;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;

import net.hugmesh.commons.security.DomainRegistry;
import net.hugmesh.commons.web.ApiException;
import net.hugmesh.homebff.domain.HomeSettingStore;
import net.hugmesh.homebff.domain.HostDomain;
import net.hugmesh.homebff.domain.RequestHost;
import net.hugmesh.homebff.security.PrincipalDomain;
import net.hugmesh.homebff.support.MemorySettingStore;
import reactor.core.publisher.Mono;
import reactor.util.context.Context;
import tools.jackson.databind.json.JsonMapper;

/** The answers used here are the shapes casbin/casdoor 3.80.0 gives. */
class CallerAccessTest {

    private static final String MAIN = "https://id.example.net";
    private static final List<GrantedAuthority> HOME = AuthorityUtils.createAuthorityList("ROLE_HOME");

    private final List<ClientRequest> asked = new ArrayList<>();
    private String servedDomain = "default";
    /** No domain chosen: the app answers on every address, as before #1643. */
    private HostDomain hostDomain = new HostDomain(new MemorySettingStore(), "");
    /** Long: the first request also loads the client's classes, which took over 200 ms in CI. */
    private Duration timeout = Duration.ofSeconds(30);

    @Test
    void aRemovalCountsOnTheNextRequestWithTheSameToken() {
        var answers = new ArrayList<>(List.of(
                account("\"groups\":[\"hugmesh/home--main--kitchen\",\"hugmesh/home--main--hall\"]"),
                account("\"groups\":[\"hugmesh/home--main--hall\"]"),
                account("\"groups\":null")));
        var access = answering(() -> ok(answers.removeFirst()));
        Jwt token = token(MAIN);   // its own claim still lists the kitchen
        assertEquals(Set.of("main/kitchen", "main/hall"), access.of(HOME, token).block().rooms());
        assertEquals(Set.of("main/hall"), access.of(HOME, token).block().rooms());
        assertEquals(Set.of(), access.of(HOME, token).block().rooms());
    }

    @Test
    void asksTheInClusterCasdoorWithTheCallersOwnToken() {
        answering(() -> ok(account("\"groups\":[]"))).of(HOME, token(MAIN + "/")).block();
        assertEquals("http://casdoor.test:8000/api/get-account", asked.get(0).url().toString());
        assertEquals("Bearer the-token", asked.get(0).headers().getFirst("Authorization"));
    }

    @Test
    void anotherBrandIsRefusedWhateverItsRolesAndGroups() {
        for (String role : List.of("ROLE_HOME", "ROLE_ADMIN")) {
            var access = answering(() -> ok(account("\"groups\":[\"hugmesh/home--main\"]")));
            var e = assertThrows(ApiException.class, () -> access.of(
                    AuthorityUtils.createAuthorityList(role), token("https://id.brand.example")).block());
            assertEquals(HttpStatus.FORBIDDEN, e.status());
        }
        assertTrue(asked.isEmpty());
    }

    @Test
    void aSuperadminCrossesDomains() {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "RS256").claim("iss", "https://id.brand.example")
                .claim("roles", List.of("superadmin")).build();
        assertTrue(answering(Mono::never).of(AuthorityUtils.createAuthorityList("ROLE_SUPERADMIN"), jwt)
                .block().unrestricted());
    }

    @Test
    void aServiceForAnotherBrandAsksThatBrandsCasdoorAtItsIssuer() {
        servedDomain = "brand";
        answering(() -> ok(account("\"groups\":[]"))).of(HOME, token("https://id.brand.example")).block();
        assertEquals("https://id.brand.example/api/get-account", asked.get(0).url().toString());
    }

    @Test
    void groupsThatAreNotAListOfNamesGrantNothing() {
        for (String groups : List.of("\"home--annex\"", "[1,null,{\"name\":\"home--annex\"}]")) {
            var access = answering(() -> ok(account("\"groups\":" + groups))).of(HOME, token(MAIN)).block();
            assertTrue(access.buildings().isEmpty() && access.rooms().isEmpty());
        }
    }

    @Test
    void isWiredFromTheBeansAndSettingsTheServiceHas() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withBean(HomeSettingStore.class, MemorySettingStore::new)
                .withUserConfiguration(DomainRegistry.class, PrincipalDomain.class, HostDomain.class, CallerAccess.class)
                .run(c -> assertNull(c.getStartupFailure()));
    }

    // ── the domain the app belongs to (hugmesh-generator#1643) ──────────

    @Test
    void aRequestAtAnotherDomainsAddressIsRefusedBeforeCasdoorIsAsked() {
        hostDomain = new HostDomain(new MemorySettingStore(), "shop.example");
        for (String host : List.of("blog.example", "shop.example.evil.test", "notshop.example", "")) {
            for (String role : List.of("ROLE_HOME", "ROLE_ADMIN", "ROLE_SUPERADMIN")) {
                var access = answering(() -> ok(account("\"groups\":[\"hugmesh/home--main\"]")));
                var e = assertThrows(ApiException.class, () -> access.of(AuthorityUtils.createAuthorityList(role),
                        token(MAIN)).contextWrite(Context.of(RequestHost.KEY, host)).block(), host + " " + role);
                assertEquals(HttpStatus.FORBIDDEN, e.status());
                assertEquals(HostDomain.OFF_HERE, e.getMessage());
            }
        }
        assertTrue(asked.isEmpty(), "nothing is asked of Casdoor for a request at the wrong address");
    }

    @Test
    void aRequestAtTheChosenDomainOrAnAddressUnderItIsServed() {
        hostDomain = new HostDomain(new MemorySettingStore(), "shop.example");
        for (String host : List.of("shop.example", "building.shop.example:443", "SHOP.EXAMPLE.")) {
            var access = answering(() -> ok(account("\"groups\":[\"hugmesh/home--main--kitchen\"]")));
            assertEquals(Set.of("main/kitchen"), access.of(HOME, token(MAIN))
                    .contextWrite(Context.of(RequestHost.KEY, host)).block().rooms(), host);
        }
    }

    @Test
    void withNoDomainChosenEveryAddressIsServed() {
        var access = answering(() -> ok(account("\"groups\":[]")));
        assertEquals(Set.of(), access.of(HOME, token(MAIN))
                .contextWrite(Context.of(RequestHost.KEY, "anything.example")).block().rooms());
    }

    @Test
    void adminsSeeEverythingWithoutALookup() {
        for (String role : List.of("ROLE_ADMIN", "ROLE_SUPERADMIN")) {
            assertTrue(answering(Mono::never).of(AuthorityUtils.createAuthorityList(role), token(MAIN))
                    .block().unrestricted());
        }
        assertTrue(asked.isEmpty());
    }

    @Test
    void aTokenCasdoorNoLongerKnowsIsA401() {
        assertEquals(HttpStatus.UNAUTHORIZED, failure(() -> ok(
                "{\"status\":\"error\",\"msg\":\"Access token doesn't exist in database\",\"data\":null}")));
    }

    @Test
    void aDisabledAccountIsA403() {
        assertEquals(HttpStatus.FORBIDDEN, failure(() -> ok(
                account("\"isForbidden\":true,\"groups\":[\"hugmesh/home--main\"]"))));
        assertEquals(HttpStatus.FORBIDDEN, failure(() -> ok(
                account("\"isDeleted\":true,\"groups\":[\"hugmesh/home--main\"]"))));
    }

    @Test
    void noUsableAnswerIsA503AndNeverTheTokensGroups() {
        List<Supplier<Mono<ClientResponse>>> broken = List.of(
                () -> Mono.error(new java.net.ConnectException("refused")),
                () -> Mono.just(ClientResponse.create(HttpStatus.BAD_GATEWAY).body("x").build()),
                () -> ok("<html>"), () -> ok(""), () -> ok("{\"status\":\"ok\",\"data\":null}"));
        for (var answer : broken) {
            assertEquals(HttpStatus.SERVICE_UNAVAILABLE, failure(answer));
        }
    }

    @Test
    void casdoorNotAnsweringInTimeIsA503() {
        timeout = Duration.ofMillis(200);
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, failure(Mono::never));
    }

    @Test
    void theErrorSaysNothingOfTheTokenOrTheAnswer() {
        var e = assertThrows(ApiException.class,
                () -> answering(() -> ok("secret-ish")).of(HOME, token(MAIN)).block());
        assertFalse(e.getMessage().contains("secret-ish") || e.getMessage().contains("the-token"));
    }

    private HttpStatus failure(Supplier<Mono<ClientResponse>> answer) {
        return assertThrows(ApiException.class,
                () -> answering(answer).of(HOME, token(MAIN)).block(Duration.ofSeconds(5))).status();
    }

    private CallerAccess answering(Supplier<Mono<ClientResponse>> answer) {
        WebClient client = WebClient.builder().exchangeFunction(req -> {
            asked.add(req);
            return answer.get();
        }).build();
        return new CallerAccess(client, new JsonMapper(), "http://casdoor.test:8000/", MAIN,
                new PrincipalDomain(new DomainRegistry(MAIN, MAIN + "=default,https://id.brand.example=brand")),
                servedDomain, hostDomain, timeout);
    }

    private static Mono<ClientResponse> ok(String body) {
        return Mono.just(ClientResponse.create(HttpStatus.OK).header("Content-Type", "application/json")
                .body(body).build());
    }

    private static String account(String fields) {
        return "{\"status\":\"ok\",\"data\":{\"name\":\"u\"," + fields + "}}";
    }

    private static Jwt token(String issuer) {
        return Jwt.withTokenValue("the-token").header("alg", "RS256").claim("iss", issuer)
                .claim("groups", List.of("hugmesh/home--main--kitchen")).build();
    }
}
