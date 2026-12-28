package net.hugmesh.homebff.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

import reactor.core.publisher.Mono;

class RequestHostTest {

    @Test
    void theForwardedAddressWinsOverTheUpstreamName() {
        var req = MockServerHttpRequest.get("http://hugmesh-home-bff-api:8080/bff/home/me")
                .header("X-Forwarded-Host", "shop.example").build();
        assertEquals("shop.example", RequestHost.of(req));
    }

    @Test
    void withoutAForwardedAddressTheHostHeaderIsUsed() {
        var req = MockServerHttpRequest.get("http://shop.example/bff/home/me").build();
        assertEquals("shop.example", RequestHost.of(req));
    }

    @Test
    void theHostHeaderWinsOverTheAddressInTheUri() {
        var req = MockServerHttpRequest.get("http://10.0.0.5:8080/bff/home/me").header("Host", "blog.example").build();
        assertEquals("blog.example", RequestHost.of(req));
    }

    @Test
    void theAddressReachesTheHandlersContext() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("http://x/bff/home/me")
                .header("X-Forwarded-Host", "building.shop.example").build());
        AtomicReference<String> seen = new AtomicReference<>();
        new RequestHost().filter(exchange, ex -> Mono.deferContextual(ctx -> {
            seen.set(ctx.getOrDefault(RequestHost.KEY, "none"));
            return Mono.empty();
        })).block();
        assertEquals("building.shop.example", seen.get());
    }
}
