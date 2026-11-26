package com.marianciuc.nexifly.gateway.filters;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marianciuc.nexifly.gateway.domain.SessionData;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.List;
import java.util.Optional;

/**
 * Phantom Token edge filter (vault 31 §2/§4, ADR-005).
 * <ol>
 *   <li>Always strips client-supplied identity headers ({@code X-User-*}, {@code X-Tenant-Id},
 *       {@code X-Company-Capabilities}, {@code X-Internal-Auth}, {@code X-Environment}, {@code X-Acting-Company-Id},
 *       {@code X-Auth-Token-Type}) and the client's {@code Authorization} header — nothing the client asserts about
 *       its identity reaches a service.</li>
 *   <li>Resolves {@code Authorization: Bearer opq_acc_…} in Redis ({@code opaque:access:<token>}, written by users)
 *       and forwards {@code Authorization: Bearer <Keycloak access JWT>} of that session plus
 *       {@code X-Correlation-Id}. Services verify the JWT themselves (JWKS, {@code iss}, {@code exp}); no HMAC.</li>
 *   <li>Protected {@code /api/**} paths without a valid opaque token → 401 ProblemDetail. Client JWTs
 *       ({@code eyJ…}) are rejected: the SPA only ever holds opaque tokens.</li>
 *   <li>Public paths (login, refresh, code exchange, logout, invitations, NIP lookup, registration, Stripe webhooks,
 *       /ws) pass without a token; when a valid token is present the session JWT is still forwarded (logout).</li>
 * </ol>
 */
@Component
@Slf4j
public class OpaqueTokenGlobalFilter implements GlobalFilter, Ordered {

    public static final String ACCESS_TOKEN_PREFIX = "opq_acc_";
    public static final String REDIS_ACCESS_PREFIX = "opaque:access:";

    /** Client headers that are never forwarded (plus every {@code X-User-*} header and {@code Authorization}). */
    static final List<String> STRIPPED_HEADERS = List.of(
            "X-User-Id", "X-Tenant-Id", "X-User-Roles", "X-Company-Capabilities", "X-User-Email",
            "X-Internal-Auth", "X-Environment", "X-Auth-Token-Type", "X-Acting-Company-Id");
    private static final String USER_HEADER_PREFIX = "x-user-";

    private record PublicRoute(HttpMethod method, String path, boolean prefix) {
        boolean matches(HttpMethod m, String p) {
            return (method == null || method.equals(m)) && (prefix ? p.startsWith(path) : p.equals(path));
        }
    }

    private static final List<PublicRoute> PUBLIC = List.of(
            new PublicRoute(HttpMethod.POST, "/api/v1/auth/login", false),
            new PublicRoute(HttpMethod.POST, "/api/v1/auth/refresh", false),
            new PublicRoute(HttpMethod.POST, "/api/v1/auth/exchange-code", false),
            new PublicRoute(null, "/api/v1/auth/logout", false),
            new PublicRoute(null, "/api/v1/auth/invitations/", true),
            new PublicRoute(HttpMethod.GET, "/api/v1/companies/validate-tax-id", false),
            new PublicRoute(HttpMethod.POST, "/api/v1/companies/register", false),
            new PublicRoute(HttpMethod.POST, "/api/v1/billing/webhooks/", true));

    private final ReactiveStringRedisTemplate redis;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public OpaqueTokenGlobalFilter(ReactiveStringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String path = request.getPath().value();
        boolean api = path.startsWith("/api/");
        boolean isPublic = !api || isPublic(request.getMethod(), path);

        ServerHttpRequest stripped = request.mutate().headers(OpaqueTokenGlobalFilter::strip).build();
        ServerWebExchange sanitized = exchange.mutate().request(stripped).build();

        Optional<String> token = bearer(request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION));
        if (token.isEmpty()) {
            return isPublic ? chain.filter(sanitized)
                    : unauthorized(exchange, "AUTH_TOKEN_MISSING", "Opaque Bearer token required");
        }
        String value = token.get();
        if (!value.startsWith(ACCESS_TOKEN_PREFIX)) {
            return isPublic ? chain.filter(sanitized)
                    : unauthorized(exchange, "AUTH_TOKEN_INVALID", "Opaque access token expected");
        }
        // Resolve the session first (Optional, never empty) and only then run the chain: chain.filter() completes
        // empty, so it must not sit upstream of a switchIfEmpty.
        return redis.opsForValue().get(REDIS_ACCESS_PREFIX + value)
                .map(this::parse)
                .defaultIfEmpty(Optional.empty())
                .map(Lookup::found)
                .onErrorResume(ex -> {
                    log.error("Token validation failed on {}: {}", path, ex.toString());
                    return Mono.just(Lookup.UNAVAILABLE);
                })
                .flatMap(lookup -> {
                    if (lookup.session() != null) {
                        return chain.filter(withIdentity(sanitized, lookup.session()));
                    }
                    if (isPublic) {
                        return chain.filter(sanitized);
                    }
                    return lookup == Lookup.UNAVAILABLE
                            ? problem(exchange, HttpStatus.SERVICE_UNAVAILABLE, "AUTH_UNAVAILABLE",
                                    "Authentication store unavailable")
                            : unauthorized(exchange, "AUTH_SESSION_EXPIRED", "Session expired or invalid token");
                });
    }

    private record Lookup(SessionData session) {
        static final Lookup UNAVAILABLE = new Lookup(null);

        static Lookup found(Optional<SessionData> s) {
            return new Lookup(s.orElse(null));
        }
    }

    /** Removes every client identity header and the client's Authorization (the opaque token stays at the edge). */
    static void strip(HttpHeaders headers) {
        STRIPPED_HEADERS.forEach(headers::remove);
        headers.remove(HttpHeaders.AUTHORIZATION);
        List<String> userHeaders = headers.headerNames().stream()
                .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(USER_HEADER_PREFIX))
                .toList();
        userHeaders.forEach(headers::remove);
    }

    /** Phantom Token: the session's Keycloak access JWT replaces the opaque token. */
    private ServerWebExchange withIdentity(ServerWebExchange exchange, SessionData s) {
        ServerHttpRequest req = exchange.getRequest().mutate()
                .headers(h -> h.setBearerAuth(s.keycloakJwt()))
                .build();
        return exchange.mutate().request(req).build();
    }

    private Optional<SessionData> parse(String payload) {
        try {
            SessionData s = objectMapper.readValue(payload, SessionData.class);
            if (s.userId() == null || s.keycloakJwt() == null || s.keycloakJwt().isBlank()) {
                // sessions issued before ADR-005 carry no JWT: treat as expired, the client logs in again
                return Optional.empty();
            }
            return Optional.of(s);
        } catch (Exception e) {
            log.warn("Malformed session payload: {}", e.getMessage());
            return Optional.empty();
        }
    }

    static boolean isPublic(HttpMethod method, String path) {
        return PUBLIC.stream().anyMatch(r -> r.matches(method, path));
    }

    private static Optional<String> bearer(String header) {
        if (header == null || header.length() < 8 || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return Optional.empty();
        }
        String token = header.substring(7).trim();
        return token.isEmpty() ? Optional.empty() : Optional.of(token);
    }

    private Mono<Void> unauthorized(ServerWebExchange exchange, String code, String detail) {
        return problem(exchange, HttpStatus.UNAUTHORIZED, code, detail);
    }

    private Mono<Void> problem(ServerWebExchange exchange, HttpStatus status, String code, String detail) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        String correlationId = Optional.ofNullable(exchange.getRequest().getHeaders().getFirst("X-Correlation-Id")).orElse("");
        String body = "{\"type\":\"about:blank\",\"title\":\"" + status.getReasonPhrase() + "\",\"status\":" + status.value()
                + ",\"code\":\"" + code + "\",\"detail\":\"" + detail + "\",\"instance\":\""
                + exchange.getRequest().getPath().value().replace("\"", "") + "\",\"correlationId\":\"" + correlationId + "\"}";
        DataBuffer buffer = response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(buffer));
    }

    /** After the correlation-id filter (HIGHEST_PRECEDENCE), before routing. */
    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 5;
    }
}
