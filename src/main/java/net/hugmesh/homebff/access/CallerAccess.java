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
    private final Duration timeout;

    @Autowired
    public CallerAccess(JsonMapper mapper,
                        @Value("${home.casdoor.base-url}") String baseUrl,
                        @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri:}") String mainIssuer) {
        this(WebClient.create(), mapper, baseUrl, mainIssuer, TIMEOUT);
    }

    CallerAccess(WebClient client, JsonMapper mapper, String baseUrl, String mainIssuer, Duration timeout) {
        this.client = client;
        this.mapper = mapper;
        this.baseUrl = trimSlash(baseUrl);
        this.mainIssuer = trimSlash(mainIssuer);
        this.timeout = timeout;
    }

    /** ADMIN and SUPERADMIN see every room of their domain; everyone else, only their groups. */
    public Mono<RoomAccess> of(Collection<? extends GrantedAuthority> authorities, Jwt jwt) {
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
