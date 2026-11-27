package com.marianciuc.nexifly.notification.ws;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code nexlify.notification.introspection.*}: where the STOMP CONNECT opaque token is introspected (vault 31 §5,
 * users {@code POST /internal/token/introspect}) and how long an active answer is cached locally.
 *
 * @param usersUrl   base URL of users (k8s {@code http://users:8081})
 * @param cacheTtl   upper bound of a cached active answer (never beyond the session JWT's {@code exp}); default 15 s,
 *                   i.e. a revoked session can open new connections for at most that long
 * @param cacheSize  entries kept before expired ones are purged (default 10 000)
 */
@ConfigurationProperties("nexlify.notification.introspection")
public record TokenIntrospectionProperties(String usersUrl, Duration cacheTtl, Integer cacheSize) {

    public TokenIntrospectionProperties {
        usersUrl = usersUrl == null || usersUrl.isBlank() ? "http://localhost:8081" : usersUrl.replaceAll("/+$", "");
        cacheTtl = cacheTtl == null || cacheTtl.isNegative() ? Duration.ofSeconds(15) : cacheTtl;
        cacheSize = cacheSize == null || cacheSize < 1 ? 10_000 : cacheSize;
    }
}
