package com.marianciuc.nexifly.commons.http;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code nexlify.internal.*}: client credentials of the confidential Keycloak client {@code nexlify-internal}
 * (service account, realm role {@code SYSTEM_INTERNAL}) used for service-to-service calls outside a user request.
 * The secret comes from the environment only ({@code NEXLIFY_INTERNAL_CLIENT_SECRET}).
 *
 * @param clientId     Keycloak client id (default {@code nexlify-internal})
 * @param clientSecret client secret; blank → system calls fail with {@link IllegalStateException}
 * @param tokenUri     Keycloak token endpoint (internal URL)
 * @param refreshSkew  a cached token is renewed this long before it expires (default 30 s)
 */
@ConfigurationProperties("nexlify.internal")
public record InternalTokenProperties(String clientId, String clientSecret, String tokenUri, Duration refreshSkew) {

    public static final String DEFAULT_TOKEN_URI =
            "http://localhost:9090/realms/nexlify/protocol/openid-connect/token";

    public InternalTokenProperties {
        clientId = clientId == null || clientId.isBlank() ? "nexlify-internal" : clientId;
        clientSecret = clientSecret == null ? "" : clientSecret;
        tokenUri = tokenUri == null || tokenUri.isBlank() ? DEFAULT_TOKEN_URI : tokenUri;
        refreshSkew = refreshSkew == null ? Duration.ofSeconds(30) : refreshSkew;
    }
}
