package com.marianciuc.nexifly.notification.ws;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.marianciuc.nexifly.commons.http.InternalRestClients;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Client of users {@code POST /internal/token/introspect} (vault 31 §5) with the system identity
 * ({@code SYSTEM_INTERNAL}, {@link InternalRestClients#forServiceAsSystem}). Active answers are cached in memory for
 * {@code min(cacheTtl, exp − now)}; inactive answers and failures are not cached (a failure rejects the CONNECT, the
 * client reconnects).
 */
@Component
@EnableConfigurationProperties(TokenIntrospectionProperties.class)
public class TokenIntrospectionClient {

    /** users' answer; {@code sub} = Nexlify user id, {@code exp} = epoch seconds of the session JWT. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Introspection(boolean active, UUID sub, UUID companyId, List<String> roles, Long exp, String email) {
    }

    private record Cached(Introspection value, Instant until) {
    }

    private static final Logger log = LoggerFactory.getLogger(TokenIntrospectionClient.class);

    private final RestClient users;
    private final TokenIntrospectionProperties props;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    @Autowired
    public TokenIntrospectionClient(InternalRestClients clients, TokenIntrospectionProperties props, Clock clock) {
        this(clients.forServiceAsSystem(props.usersUrl()), props, clock);
    }

    TokenIntrospectionClient(RestClient users, TokenIntrospectionProperties props, Clock clock) {
        this.users = users;
        this.props = props;
        this.clock = clock;
    }

    /** @return the active introspection of {@code opaqueToken}, empty when inactive or users is unreachable */
    public Optional<Introspection> introspect(String opaqueToken) {
        Instant now = clock.instant();
        Cached hit = cache.get(opaqueToken);
        if (hit != null && hit.until().isAfter(now)) {
            return Optional.of(hit.value());
        }
        Optional<Introspection> fresh = call(opaqueToken).filter(i -> i.active() && i.sub() != null);
        fresh.ifPresentOrElse(i -> remember(opaqueToken, i, now), () -> cache.remove(opaqueToken));
        return fresh;
    }

    private Optional<Introspection> call(String token) {
        try {
            return Optional.ofNullable(users.post().uri("/internal/token/introspect")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("token", token))
                    .retrieve()
                    .body(Introspection.class));
        } catch (RuntimeException e) {
            log.warn("Token introspection unavailable: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private void remember(String token, Introspection i, Instant now) {
        Instant until = now.plus(props.cacheTtl());
        if (i.exp() != null && Instant.ofEpochSecond(i.exp()).isBefore(until)) {
            until = Instant.ofEpochSecond(i.exp());
        }
        if (!until.isAfter(now)) {
            return;
        }
        if (cache.size() >= props.cacheSize()) {
            cache.values().removeIf(c -> !c.until().isAfter(now));
            if (cache.size() >= props.cacheSize()) {
                cache.clear();
            }
        }
        cache.put(token, new Cached(i, until));
    }

    int cachedEntries() {
        return cache.size();
    }
}
