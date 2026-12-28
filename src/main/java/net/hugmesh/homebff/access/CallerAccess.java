package net.hugmesh.homebff.access;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import net.hugmesh.commons.web.ApiException;
import net.hugmesh.homebff.domain.HostDomain;
import net.hugmesh.homebff.domain.RequestHost;
import net.hugmesh.homebff.security.PrincipalDomain;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Which rooms the caller may use RIGHT NOW. The groups are read from Casdoor on every request, not
 * from the token: a token carries the groups of the moment it was issued, for up to a week, and
 * removing someone from a room must take effect at once. Nothing is cached, for the same reason.
 *
 * <p>The question is asked with the caller's own token ({@code GET /api/get-account}), so this
 * service holds no Casdoor credential and can only ever read the account of whoever is calling.
 *
 * <p>This service fronts ONE Home Assistant, whose rooms carry no domain, so it serves one domain
 * ({@code home.domain}). Someone signed in through another brand's Casdoor is refused, whatever
 * their roles: their ADMIN is an admin elsewhere, and their brand could name a group after a
 * building here. SUPERADMIN is the platform's own and crosses domains.
 *
 * <p>Fails closed: no answer from Casdoor is a 503, never "use the token's groups instead".
 */
@Component
public class CallerAccess {

    private static final Logger log = LoggerFactory.getLogger(CallerAccess.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final WebClient client;
    private final JsonMapper mapper;
    private final String baseUrl;
    private final String mainIssuer;
    private final PrincipalDomain principalDomain;
    private final String servedDomain;
    private final HostDomain hostDomain;
    private final Duration timeout;

    @Autowired
    public CallerAccess(JsonMapper mapper,
                        @Value("${home.casdoor.base-url}") String baseUrl,
                        @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri:}") String mainIssuer,
                        PrincipalDomain principalDomain,
                        @Value("${home.domain:default}") String servedDomain,
                        HostDomain hostDomain) {
        this(WebClient.create(), mapper, baseUrl, mainIssuer, principalDomain, servedDomain, hostDomain, TIMEOUT);
    }

    CallerAccess(WebClient client, JsonMapper mapper, String baseUrl, String mainIssuer,
                 PrincipalDomain principalDomain, String servedDomain, HostDomain hostDomain, Duration timeout) {
        this.client = client;
        this.mapper = mapper;
        this.baseUrl = trimSlash(baseUrl);
        this.mainIssuer = trimSlash(mainIssuer);
        this.principalDomain = principalDomain;
        this.servedDomain = servedDomain;
        this.hostDomain = hostDomain;
        this.timeout = timeout;
    }

    /** ADMIN of the served domain and SUPERADMIN see every room; everyone else, only their groups. */
    public Mono<RoomAccess> of(Collection<? extends GrantedAuthority> authorities, Jwt jwt) {
        // First the domain the app belongs to (hugmesh-generator#1643): a request that arrived at
        // another domain's address is refused before anything is asked of Casdoor.
        return Mono.deferContextual(ctx -> hostDomain.allows(ctx.getOrDefault(RequestHost.KEY, "")))
                .flatMap(here -> here ? decide(authorities, jwt)
                        : Mono.error(ApiException.forbidden(HostDomain.OFF_HERE)));
    }

    private Mono<RoomAccess> decide(Collection<? extends GrantedAuthority> authorities, Jwt jwt) {
        String domain = principalDomain.forScope(jwt);      // null: SUPERADMIN, every domain
        if (domain != null && !domain.equals(servedDomain)) {
            return Mono.error(ApiException.forbidden(
                    "Home and building management is not set up for your domain."));
        }
        boolean all = authorities.stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(n -> n.equals("ROLE_ADMIN") || n.equals("ROLE_SUPERADMIN"));
        return all ? Mono.just(RoomAccess.everything()) : currentGroups(jwt).map(RoomAccess::fromGroups);
    }

    private Mono<List<String>> currentGroups(Jwt jwt) {
        return client.get()
                .uri(casdoorOf(jwt) + "/api/get-account")
                .headers(h -> h.setBearerAuth(jwt.getTokenValue()))
                .retrieve()
                .bodyToMono(String.class)
                .timeout(timeout)
                .map(this::groups)
                .switchIfEmpty(Mono.error(() -> new IllegalStateException("empty answer")))
                .onErrorMap(e -> !(e instanceof ApiException), CallerAccess::unavailable);
    }

    /**
     * The mesh's own Casdoor is reached at its in-cluster address, because its issuer is a public
     * name that need not resolve here. Any other brand's Casdoor is reached at its issuer, which
     * the resource server has already checked against the trusted list.
     */
    private String casdoorOf(Jwt jwt) {
        String issuer = trimSlash(jwt.getClaimAsString("iss"));
        return issuer.isEmpty() || issuer.equals(mainIssuer) ? baseUrl : issuer;
    }

    /** Casdoor answers HTTP 200 for failures too, and still answers for a disabled account. */
    private List<String> groups(String json) {
        JsonNode body = mapper.readTree(json);
        String status = body.path("status").asString("");
        if (status.equals("error")) {
            throw ApiException.unauthorized("Your sign-in is no longer valid. Sign in again.");
        }
        JsonNode account = body.path("data");
        if (!status.equals("ok") || !account.isObject()) {
            throw new IllegalStateException("no account in the answer");
        }
        if (account.path("isForbidden").asBoolean(false) || account.path("isDeleted").asBoolean(false)) {
            throw ApiException.forbidden("This account is disabled.");
        }
        List<String> groups = new ArrayList<>();
        for (JsonNode g : account.path("groups")) {
            if (g.isString()) {
                groups.add(g.asString());
            }
        }
        return groups;
    }

    private static ApiException unavailable(Throwable e) {
        // the class or status only: never the token, never Casdoor's answer
        log.warn("Room access could not be read from Casdoor: {}", e instanceof WebClientResponseException r
                ? "HTTP " + r.getStatusCode().value() : e.getClass().getSimpleName());
        return ApiException.serviceUnavailable("Your room access cannot be checked right now.");
    }

    private static String trimSlash(String s) {
        return s == null ? "" : s.strip().replaceAll("/+$", "");
    }
}
