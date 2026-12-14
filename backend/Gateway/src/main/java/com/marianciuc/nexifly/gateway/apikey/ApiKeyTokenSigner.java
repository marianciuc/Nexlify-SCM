package com.marianciuc.nexifly.gateway.apikey;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

/**
 * Mints the short-lived JWT that stands in for an API key towards the resource servers (ADR-005 addendum, WS-0b):
 * ES256, {@code iss = nexlify-gateway-api-key}, claims in the shape of the Keycloak access token the services already
 * read ({@code user_id} = connection id, {@code company_id}, {@code realm_access.roles = [INTEGRATION_CLIENT]},
 * {@code capabilities}). The services that accept it hold only the matching public key.
 */
public class ApiKeyTokenSigner {

    public static final String ISSUER = "nexlify-gateway-api-key";
    public static final String ROLE = "INTEGRATION_CLIENT";

    private final ECDSASigner signer;
    private final Clock clock;
    private final long ttlSeconds;

    public ApiKeyTokenSigner(ApiKeyProperties properties, Clock clock) {
        this.clock = clock;
        this.ttlSeconds = properties.tokenTtl().toSeconds();
        try {
            ECPrivateKey key = (ECPrivateKey) KeyFactory.getInstance("EC").generatePrivate(
                    new PKCS8EncodedKeySpec(Base64.getDecoder().decode(properties.signingKey().trim())));
            this.signer = new ECDSASigner(key);
        } catch (GeneralSecurityException | JOSEException | IllegalArgumentException | ClassCastException e) {
            throw new IllegalStateException("nexlify.gateway.api-key.signing-key is not a base64 PKCS#8 EC key", e);
        }
    }

    /** Name of the claim that binds the token to the exact key used (SHA-256 of the key). */
    public static final String KEY_HASH_CLAIM = "api_key_hash";

    public String sign(ApiKeyEntry entry, String keyHash) {
        Instant now = clock.instant();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject(entry.connectionId())
                .jwtID(UUID.randomUUID().toString())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(ttlSeconds)))
                .claim("user_id", entry.connectionId())
                .claim("company_id", entry.companyId())
                .claim("api_key_id", entry.connectionId())
                .claim(KEY_HASH_CLAIM, keyHash)
                .claim("capabilities", List.copyOf(entry.capabilities()))
                .claim("realm_access", Map.of("roles", List.of(ROLE)))
                .build();
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.ES256), claims);
            jwt.sign(signer);
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("Cannot sign the API-key token", e);
        }
    }
}
