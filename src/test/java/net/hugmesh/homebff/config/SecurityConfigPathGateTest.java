package net.hugmesh.homebff.config;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.ResolvableType;
import org.springframework.security.authentication.ReactiveAuthenticationManager;
import org.springframework.security.authentication.ReactiveAuthenticationManagerResolver;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.web.server.WebFilterChainProxy;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;

import net.hugmesh.commons.security.DomainRegistry;
import reactor.core.publisher.Mono;

/**
 * The path rules of the production filter chain, driven end to end. The bearer token here IS
 * the role: token checking belongs to the shared commons code and is replaced by a stub.
 */
class SecurityConfigPathGateTest {

    private final WebTestClient client = client();

    @ParameterizedTest
    @CsvSource({
            // a person's own access: every home role, and nobody without one
            "HOME, /bff/home/me, 200",
            "HOME_MANAGER, /bff/home/me, 200",
            "HOME_CAMERA, /bff/home/me, 200",
            "HOME_KIOSK, /bff/home/me, 200",
            "ADMIN, /bff/home/me, 200",
            "SUPERADMIN, /bff/home/me, 200",
            "USER, /bff/home/me, 403",
            // HOME_CAMERA opens camera feeds and nothing else
            "HOME_CAMERA, /bff/home/camera/1, 200",
            "HOME_CAMERA, /bff/home/rooms, 403",
            "HOME_CAMERA, /bff/home/me/other, 403",
            "HOME, /bff/home/camera/1, 403",
            "HOME, /bff/home/rooms, 200",
            "HOME, /bff/home/manager/x, 403",
            "HOME_MANAGER, /bff/home/manager/x, 200",
            "HOME_MANAGER, /bff/home/admin/x, 403",
            "ADMIN, /bff/home/admin/x, 200",
    })
    void role_reaches_only_its_paths(String role, String path, int status) {
        client.get().uri(path).header("Authorization", "Bearer " + role)
                .exchange().expectStatus().isEqualTo(status);
    }

    @Test
    void a_manager_can_write_without_a_csrf_cookie() {
        client.put().uri("/bff/home/manager/x").header("Authorization", "Bearer HOME_MANAGER")
                .exchange().expectStatus().isOk();
        client.put().uri("/bff/home/manager/x").header("Authorization", "Bearer HOME")
                .exchange().expectStatus().isForbidden();
    }

    @Test
    void anonymous_is_refused() {
        client.get().uri("/bff/home/me").exchange().expectStatus().isUnauthorized();
    }

    private static WebTestClient client() {
        DomainRegistry registry = new DomainRegistry("https://a.example",
                "https://a.example=brandx,https://b.example=brandy");
        SecurityConfig config = new SecurityConfig(registry, roleTokenResolver(), false, 600_000L);
        return WebTestClient.bindToController(new Probe())
                .webFilter(new WebFilterChainProxy(config.filterChain(ServerHttpSecurity.http())))
                .build();
    }

    private static ObjectProvider<ReactiveAuthenticationManagerResolver<ServerWebExchange>> roleTokenResolver() {
        ReactiveAuthenticationManager manager = auth -> {
            String role = ((BearerTokenAuthenticationToken) auth).getToken();
            return Mono.just(UsernamePasswordAuthenticationToken.authenticated("test", null,
                    AuthorityUtils.createAuthorityList(List.of("ROLE_" + role))));
        };
        ReactiveAuthenticationManagerResolver<ServerWebExchange> resolver = exchange -> Mono.just(manager);
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("tenantResolver", resolver);
        return beans.getBeanProvider(ResolvableType.forClass(ReactiveAuthenticationManagerResolver.class));
    }

    /** Answers 200 everywhere, so a refusal can only come from the filter chain. */
    @RestController
    static class Probe {
        @RequestMapping("/bff/home/{*rest}")
        Mono<String> ok() {
            return Mono.just("ok");
        }
    }
}
