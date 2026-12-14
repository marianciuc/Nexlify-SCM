package com.marianciuc.nexifly.gateway.filters;

import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.Optional;
import java.util.UUID;

@Component
@Slf4j
public class RequestResponseLoggingGlobalFilter implements GlobalFilter, Ordered {

    private static final String CORRELATION_ID_HEADER = "X-Correlation-Id";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();

        // Client value is kept only if it is a UUID (services parse it as one); otherwise a new id is generated.
        String correlationId = Optional.ofNullable(request.getHeaders().getFirst(CORRELATION_ID_HEADER))
                .filter(RequestResponseLoggingGlobalFilter::isUuid)
                .orElseGet(() -> UUID.randomUUID().toString());

        ServerHttpRequest mutatedRequest = request.mutate()
                .headers(h -> h.set(CORRELATION_ID_HEADER, correlationId))
                .build();

        // set (not add) right before commit: the proxied response already carries the services' X-Correlation-Id
        // (CorrelationIdFilter), and an early add() left two header values ("id, id") on every routed answer.
        exchange.getResponse().beforeCommit(() -> {
            exchange.getResponse().getHeaders().set(CORRELATION_ID_HEADER, correlationId);
            return Mono.empty();
        });

        long startTime = System.currentTimeMillis();
        log.info("[{}] --> {} {}", correlationId, request.getMethod(), request.getURI().getRawPath());

        return chain.filter(exchange.mutate().request(mutatedRequest).build())
                .doFinally(signalType -> {
                    long duration = System.currentTimeMillis() - startTime;
                    HttpStatusCode status = exchange.getResponse().getStatusCode();
                    log.info("[{}] <-- {} {} ({} ms)", correlationId, status != null ? status.value() : "-", request.getURI().getRawPath(), duration);
                });
    }

    static boolean isUuid(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        try {
            UUID.fromString(value.trim());
            return value.trim().length() == 36;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
