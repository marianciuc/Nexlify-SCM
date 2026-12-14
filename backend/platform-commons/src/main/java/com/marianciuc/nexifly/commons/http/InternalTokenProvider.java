package com.marianciuc.nexifly.commons.http;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Client-credentials access token of {@code nexlify-internal} (the system identity of service-to-service calls,
 * ADR-005). The token is cached until {@code refreshSkew} before its {@code expires_in}; concurrent callers share
 * one fetch. Uses its own plain {@link RestClient} (no interceptors), so it can never recurse into itself.
 */
public class InternalTokenProvider {

    private static final Logger log = LoggerFactory.getLogger(InternalTokenProvider.class);

    private final InternalTokenProperties properties;
    private final Clock clock;
    private final RestClient http;
    private final ReentrantLock lock = new ReentrantLock();
    private volatile String token;
    private volatile Instant renewAt = Instant.MIN;

    public InternalTokenProvider(InternalTokenProperties properties, Clock clock) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.clock = Objects.requireNonNull(clock, "clock");
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(5));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    /**
     * @return a valid access token (raw JWT) of the system identity
     * @throws IllegalStateException when no client secret is configured or Keycloak refuses the client
     */
    public String accessToken() {
        String current = token;
        if (current != null && clock.instant().isBefore(renewAt)) {
            return current;
        }
        lock.lock();
        try {
            if (token != null && clock.instant().isBefore(renewAt)) {
                return token;
            }
            fetch();
            return token;
        } finally {
            lock.unlock();
        }
    }

    /** Drops the cached token (e.g. after a 401 from a receiver). */
    public void invalidate() {
        renewAt = Instant.MIN;
    }

    @SuppressWarnings("unchecked")
    private void fetch() {
        if (properties.clientSecret().isBlank()) {
            throw new IllegalStateException("System service-to-service call refused: nexlify.internal.client-secret "
                    + "(env NEXLIFY_INTERNAL_CLIENT_SECRET) is not configured");
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", properties.clientId());
        form.add("client_secret", properties.clientSecret());
        Map<String, Object> body;
        try {
            body = http.post().uri(properties.tokenUri())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(Map.class);
        } catch (RestClientException e) {
            throw new IllegalStateException("Cannot obtain a client-credentials token for " + properties.clientId()
                    + " from " + properties.tokenUri() + ": " + e.getMessage(), e);
        }
        Object accessToken = body == null ? null : body.get("access_token");
        if (!(accessToken instanceof String value) || value.isBlank()) {
            throw new IllegalStateException("Token endpoint returned no access_token for " + properties.clientId());
        }
        long expiresIn = body.get("expires_in") instanceof Number n ? n.longValue() : 60L;
        Instant now = clock.instant();
        Instant renew = now.plusSeconds(expiresIn).minus(properties.refreshSkew());
        token = value;
        renewAt = renew.isAfter(now) ? renew : now.plusSeconds(Math.max(1, expiresIn / 2));
        log.debug("Fetched system token for {} (expires in {} s)", properties.clientId(), expiresIn);
    }
}
