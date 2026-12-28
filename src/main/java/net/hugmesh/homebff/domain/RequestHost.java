package net.hugmesh.homebff.domain;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;

import reactor.core.publisher.Mono;

/**
 * Puts the address a request arrived at into the Reactor context, where {@code CallerAccess}
 * checks it against {@link HostDomain}. A filter and not a controller argument, so no handler can
 * forget to pass it.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestHost implements WebFilter {

    /** The context key; the value is the address, or "" when the request named none. */
    public static final String KEY = RequestHost.class.getName();

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String host = of(exchange.getRequest());
        return chain.filter(exchange).contextWrite(ctx -> ctx.put(KEY, host));
    }

    /**
     * {@code X-Forwarded-Host} when present, otherwise {@code Host}, otherwise the host of the
     * request's URI (which the server builds from {@code Host}), otherwise "".
     */
    static String of(ServerHttpRequest request) {
        String forwarded = request.getHeaders().getFirst("X-Forwarded-Host");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded;
        }
        String host = request.getHeaders().getFirst("Host");
        if (host != null && !host.isBlank()) {
            return host;
        }
        String uriHost = request.getURI().getHost();
        return uriHost == null ? "" : uriHost;
    }
}
