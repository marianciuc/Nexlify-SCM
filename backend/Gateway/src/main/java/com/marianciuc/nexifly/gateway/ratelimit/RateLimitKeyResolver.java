package com.marianciuc.nexifly.gateway.ratelimit;

import java.net.InetSocketAddress;

import com.marianciuc.nexifly.gateway.domain.SessionData;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Rate-limit key: the authenticated user of the session that {@code OpaqueTokenGlobalFilter} resolved
 * ({@code user:<userId>}), otherwise the client's TCP peer address ({@code ip:<address>}). Never a client-sent header
 * ({@code X-Tenant-Id}, {@code X-Forwarded-For}, the raw token): the client controls them and could rotate them to
 * escape the limit (ADR-005).
 */
public class RateLimitKeyResolver implements KeyResolver {

    @Override
    public Mono<String> resolve(ServerWebExchange exchange) {
        Object session = exchange.getAttributes().get(SessionData.EXCHANGE_ATTRIBUTE);
        if (session instanceof SessionData s && s.userId() != null) {
            return Mono.just("user:" + s.userId());
        }
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        if (remote != null && remote.getAddress() != null) {
            return Mono.just("ip:" + remote.getAddress().getHostAddress());
        }
        return Mono.just("anonymous");
    }
}
