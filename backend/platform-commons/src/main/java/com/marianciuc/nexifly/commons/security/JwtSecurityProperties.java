package com.marianciuc.nexifly.commons.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code nexlify.security.jwt.*} (env {@code NEXLIFY_SECURITY_JWT_JWK_SET_URI}, {@code NEXLIFY_SECURITY_JWT_ISSUER}).
 * Defaults fit the dev compose stack (Keycloak on {@code localhost:9090}); in k8s the JWKS is fetched over the
 * internal service URL while {@code iss} must equal the public issuer (Keycloak started with {@code KC_HOSTNAME}).
 *
 * @param jwkSetUri Keycloak JWKS endpoint used to verify signatures
 * @param issuer    required value of the {@code iss} claim
 * @param apiKeyPublicKey optional, base64 X.509 DER of the EC (P-256) public key of the gateway's API-key signer
 *                  ({@code NEXLIFY_SECURITY_JWT_API_KEY_PUBLIC_KEY}). When set the service also accepts JWTs with
 *                  {@code iss = nexlify-gateway-api-key} signed by it (WS-0b); unset = API-key tokens are rejected
 */
@ConfigurationProperties("nexlify.security.jwt")
public record JwtSecurityProperties(String jwkSetUri, String issuer, String apiKeyPublicKey) {

    public static final String JWK_SET_URI_PROPERTY = "nexlify.security.jwt.jwk-set-uri";
    public static final String DEFAULT_ISSUER = "http://localhost:9090/realms/nexlify";
    public static final String DEFAULT_JWK_SET_URI = DEFAULT_ISSUER + "/protocol/openid-connect/certs";

    public JwtSecurityProperties {
        jwkSetUri = jwkSetUri == null || jwkSetUri.isBlank() ? DEFAULT_JWK_SET_URI : jwkSetUri;
        issuer = issuer == null || issuer.isBlank() ? DEFAULT_ISSUER : issuer;
        apiKeyPublicKey = apiKeyPublicKey == null || apiKeyPublicKey.isBlank() ? null : apiKeyPublicKey.trim();
    }
}
