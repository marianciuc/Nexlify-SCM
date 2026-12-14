package com.marianciuc.nexifly.gateway.apikey;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marianciuc.nexifly.gateway.domain.SessionData;
import com.marianciuc.nexifly.gateway.filters.OpaqueTokenGlobalFilter;
import com.marianciuc.nexifly.gateway.web.GatewayProblems;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Mono;

/**
 * Logs a machine in by company API key (WS-0b), before {@link OpaqueTokenGlobalFilter}. A request carries the key as
 * {@code Authorization: ApiKey <key>} or {@code X-Api-Key: <key>} (the latter only when no Authorization header is
 * sent). Steps: SHA-256 of the key → {@code apikey:v1:<hash>} in Redis (written by integration; deleted on revoke, so
 * a revoked key stops at once) → plan flag → path allow-list → a short-lived ES256 JWT in {@code Authorization:
 * Bearer}, replacing the key, which never leaves the gateway and is never logged. Identity headers of the client are
 * stripped exactly as for sessions; the tenant comes only from the Redis entry. The rate limiter keys on the
 * connection ({@code user:<connectionId>}, policy {@code nexlify-apikey}). Requests without an API key pass untouched.
 * <ul>
 *   <li>401 {@code API_KEY_INVALID} unknown, revoked or malformed key;</li>
 *   <li>402 {@code FEATURE_NOT_IN_PLAN} the company's plan has no feature API;</li>
 *   <li>403 {@code API_KEY_SCOPE_DENIED} path outside what an API key may reach;</li>
 *   <li>503 {@code AUTH_UNAVAILABLE} Redis down, {@code API_KEY_AUTH_DISABLED} no signing key configured.</li>
 * </ul>
 */
@Slf4j
public class ApiKeyAuthGlobalFilter implements GlobalFilter, Ordered {

    public static final String SCHEME = "ApiKey";
    public static final String HEADER = "X-Api-Key";
    public static final String KEY_PREFIX = "nx_live_";
    public static final String REDIS_KEY = "apikey:v1:";
    public static final String REDIS_LAST_USED = "apikey:lastused";
    /** Exchange attribute: this request was authenticated by an API key (read by the opaque-token and rate-limit filters). */
    public static final String EXCHANGE_ATTRIBUTE = "nexlify.apikey";
    static final int MAX_KEY_LENGTH = 128;

    private record Rule(List<HttpMethod> methods, PathPattern pattern) {
        boolean matches(HttpMethod method, PathContainer path) {
            return (methods.isEmpty() || methods.contains(method)) && pattern.matches(path);
        }
    }

    private static final PathPatternParser PARSER = new PathPatternParser();
    /** What an API key may call: imports (all methods) and exports (read only). Everything else is a human's. */
    private static final List<Rule> ALLOWED = List.of(
            new Rule(List.of(), PARSER.parse("/api/v1/imports")),
            new Rule(List.of(), PARSER.parse("/api/v1/imports/**")),
            new Rule(List.of(HttpMethod.GET, HttpMethod.HEAD), PARSER.parse("/api/v1/exports")),
            new Rule(List.of(HttpMethod.GET, HttpMethod.HEAD), PARSER.parse("/api/v1/exports/**")));

    private final ReactiveStringRedisTemplate redis;
    private final ApiKeyTokenSigner signer;
    private final Clock clock;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ApiKeyAuthGlobalFilter(ReactiveStringRedisTemplate redis, ApiKeyTokenSigner signer, Clock clock) {
        this.redis = redis;
        this.signer = signer;
        this.clock = clock;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        if (!request.getPath().value().startsWith("/api/")) {
            return chain.filter(exchange);
        }
        Optional<String> key = extract(request.getHeaders());
        if (key.isEmpty()) {
            if (request.getHeaders().getFirst(HEADER) != null) { // X-Api-Key next to a Bearer: never forwarded
                return chain.filter(exchange.mutate().request(request.mutate().headers(h -> h.remove(HEADER)).build()).build());
            }
            return chain.filter(exchange);
        }
        ServerWebExchange sanitized = exchange.mutate()
                .request(request.mutate().headers(ApiKeyAuthGlobalFilter::strip).build()).build();
        if (signer == null) {
            return GatewayProblems.write(exchange, HttpStatus.SERVICE_UNAVAILABLE, "API_KEY_AUTH_DISABLED",
                    "API key login is not configured");
        }
        String value = key.get();
        if (!value.startsWith(KEY_PREFIX) || value.length() > MAX_KEY_LENGTH) {
            return invalid(exchange);
        }
        String keyHash = sha256(value);
        return redis.opsForValue().get(REDIS_KEY + keyHash)
                .map(payload -> new Lookup(parse(payload).orElse(null), false))
                .defaultIfEmpty(Lookup.UNKNOWN)
                .onErrorResume(ex -> {
                    log.error("API key lookup failed on {}: {}", request.getPath().value(), ex.toString());
                    return Mono.just(Lookup.UNAVAILABLE);
                })
                .flatMap(lookup -> {
                    if (lookup.unavailable()) {
                        return GatewayProblems.write(exchange, HttpStatus.SERVICE_UNAVAILABLE, "AUTH_UNAVAILABLE",
                                "Authentication store unavailable");
                    }
                    return lookup.entry() == null ? invalid(exchange) : authorize(sanitized, lookup.entry(), keyHash, chain);
                });
    }

    private record Lookup(ApiKeyEntry entry, boolean unavailable) {
        static final Lookup UNKNOWN = new Lookup(null, false);
        static final Lookup UNAVAILABLE = new Lookup(null, true);
    }

    private Mono<Void> authorize(ServerWebExchange exchange, ApiKeyEntry entry, String keyHash, GatewayFilterChain chain) {
        if (!entry.featureApi()) {
            return GatewayProblems.write(exchange, HttpStatus.PAYMENT_REQUIRED, "FEATURE_NOT_IN_PLAN",
                    "Feature API is not included in the current plan");
        }
        ServerHttpRequest request = exchange.getRequest();
        PathContainer path = request.getPath().pathWithinApplication();
        if (ALLOWED.stream().noneMatch(r -> r.matches(request.getMethod(), path))) {
            return GatewayProblems.write(exchange, HttpStatus.FORBIDDEN, "API_KEY_SCOPE_DENIED",
                    "An API key cannot call this endpoint");
        }
        String jwt = signer.sign(entry, keyHash);
        SessionData identity = new SessionData(UUID.fromString(entry.connectionId()), null,
                UUID.fromString(entry.companyId()), List.of(ApiKeyTokenSigner.ROLE), entry.capabilities(), jwt);
        exchange.getAttributes().put(SessionData.EXCHANGE_ATTRIBUTE, identity);
        exchange.getAttributes().put(EXCHANGE_ATTRIBUTE, entry);
        ServerHttpRequest authenticated = request.mutate().headers(h -> h.setBearerAuth(jwt)).build();
        // audit: the gateway only marks the use; integration folds it into connections.last_used_at
        redis.opsForHash().put(REDIS_LAST_USED, entry.connectionId(), Long.toString(clock.millis()))
                .onErrorResume(ex -> Mono.empty())
                .subscribe();
        return chain.filter(exchange.mutate().request(authenticated).build());
    }

    private Mono<Void> invalid(ServerWebExchange exchange) {
        return GatewayProblems.write(exchange, HttpStatus.UNAUTHORIZED, "API_KEY_INVALID",
                "API key is invalid or revoked");
    }

    private Optional<ApiKeyEntry> parse(String payload) {
        try {
            ApiKeyEntry e = objectMapper.readValue(payload, ApiKeyEntry.class);
            if (e.connectionId() == null || e.companyId() == null) {
                return Optional.empty();
            }
            UUID.fromString(e.connectionId());
            UUID.fromString(e.companyId());
            return Optional.of(e);
        } catch (Exception e) {
            log.warn("Malformed API key entry: {}", e.getMessage());
            return Optional.empty();
        }
    }

    /** {@code Authorization: ApiKey <key>}, else {@code X-Api-Key} when there is no Authorization header at all. */
    static Optional<String> extract(HttpHeaders headers) {
        String auth = headers.getFirst(HttpHeaders.AUTHORIZATION);
        if (auth != null) {
            int n = SCHEME.length() + 1;
            if (auth.length() > n && auth.regionMatches(true, 0, SCHEME + " ", 0, n)) {
                String k = auth.substring(n).trim();
                return k.isEmpty() ? Optional.empty() : Optional.of(k);
            }
            return Optional.empty();
        }
        String header = headers.getFirst(HEADER);
        return header == null || header.isBlank() ? Optional.empty() : Optional.of(header.trim());
    }

    static void strip(HttpHeaders headers) {
        OpaqueTokenGlobalFilter.strip(headers);
        headers.remove(HEADER);
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Before {@link OpaqueTokenGlobalFilter} (HIGHEST_PRECEDENCE + 5), after the correlation-id filter. */
    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 4;
    }
}
