package com.marianciuc.nexifly.commons.test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.security.GatewayAuthenticationToken;
import com.marianciuc.nexifly.commons.security.JwtCurrentUserConverter;
import com.marianciuc.nexifly.commons.security.JwtSecurityProperties;
import com.marianciuc.nexifly.commons.security.NexlifyClaims;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * Keycloak-shaped access tokens for tests, signed with a fixed test RSA key (ADR-005). With the fixtures on the
 * test classpath, {@link TestJwtDecoderAutoConfiguration} makes the service accept exactly these tokens.
 *
 * <pre>{@code
 * mvc.perform(get("/api/v1/orders").header("Authorization", TestJwts.bearer(USER, COMPANY, "PURCHASER", "BUY")));
 * mvc.perform(post("/api/v1/orders/imports").header("Authorization", TestJwts.system())
 *         .header("X-Acting-Company-Id", buyer));
 * String expired = TestJwts.builder().userId(USER).roles("PURCHASER").expired().bearer();
 * }</pre>
 */
public final class TestJwts {

    /** Issuer of every test token; equals the default {@code nexlify.security.jwt.issuer}. */
    public static final String ISSUER = JwtSecurityProperties.DEFAULT_ISSUER;
    public static final String KEY_ID = "nexlify-test-key";
    public static final UUID SYSTEM_USER_ID = UUID.fromString(NexlifyClaims.SYSTEM_USER_ID);
    public static final UUID SYSTEM_COMPANY_ID = UUID.fromString(NexlifyClaims.SYSTEM_COMPANY_ID);

    private static final RSAKey SIGNING_KEY = rsaKey("nexlify/test-jwt-signing-key.pem", KEY_ID);
    /** Same key id, other key: a forged token that looks legitimate. */
    private static final RSAKey FOREIGN_KEY = rsaKey("nexlify/test-jwt-foreign-key.pem", KEY_ID);
    private static final NimbusJwtEncoder ENCODER = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(SIGNING_KEY)));
    private static final NimbusJwtEncoder FOREIGN_ENCODER =
            new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(FOREIGN_KEY)));

    private TestJwts() {
    }

    // ------------------------------------------------------------------------------------------- shortcuts

    /**
     * {@code "Bearer <jwt>"} — drop-in for the former identity headers ({@code X-User-Id}, {@code X-Tenant-Id},
     * {@code X-User-Roles}, {@code X-Company-Capabilities}): same values, roles/capabilities comma-separated.
     */
    public static String bearer(String userId, String companyId, String roles, String capabilities) {
        return builder().userId(userId).companyId(companyId).roles(csv(roles)).capabilities(csv(capabilities)).bearer();
    }

    public static String bearer(UUID userId, UUID companyId, Collection<String> roles, Collection<String> capabilities) {
        return builder().userId(userId).companyId(companyId).roles(roles).capabilities(capabilities).bearer();
    }

    /** Raw JWT (no {@code Bearer } prefix). */
    public static String token(UUID userId, UUID companyId, Collection<String> roles, Collection<String> capabilities) {
        return builder().userId(userId).companyId(companyId).roles(roles).capabilities(capabilities).build();
    }

    /** {@code "Bearer <jwt>"} of the {@code nexlify-internal} service account (role {@code SYSTEM_INTERNAL}). */
    public static String system() {
        return builder().userId(SYSTEM_USER_ID).companyId(SYSTEM_COMPANY_ID).roles(NexlifyClaims.SYSTEM_ROLE)
                .email(null).bearer();
    }

    /**
     * Authentication as the resource server would build it, for tests that set the {@code SecurityContext}
     * directly ({@code SecurityContextHolder.getContext().setAuthentication(TestJwts.authentication(...))}).
     */
    public static GatewayAuthenticationToken authentication(UUID userId, UUID companyId, Collection<String> roles,
                                                            Collection<String> capabilities) {
        return new JwtCurrentUserConverter().convert(decoder().decode(token(userId, companyId, roles, capabilities)));
    }

    public static CurrentUser user(UUID userId, UUID companyId, Collection<String> roles, Collection<String> caps) {
        return authentication(userId, companyId, roles, caps).getPrincipal();
    }

    /** Decoder that accepts tokens signed with the test key and issued by {@link #ISSUER}. */
    public static JwtDecoder decoder() {
        return decoder(ISSUER);
    }

    public static JwtDecoder decoder(String issuer) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(publicKey()).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuer));
        return decoder;
    }

    public static Jwt decode(String token) {
        return decoder().decode(token.startsWith("Bearer ") ? token.substring(7) : token);
    }

    /** JWKS document ({@code {"keys":[…]}}) of the test key, for tests that stub a Keycloak JWKS endpoint. */
    public static String jwkSetJson() {
        return new JWKSet(SIGNING_KEY.toPublicJWK()).toString();
    }

    public static RSAPublicKey publicKey() {
        try {
            return SIGNING_KEY.toRSAPublicKey();
        } catch (com.nimbusds.jose.JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    // ------------------------------------------------------------------------------------------- builder

    /** Fluent token builder; defaults: random user, no company, no roles, issued now, valid 5 minutes. */
    public static final class Builder {

        private UUID userId = UUID.randomUUID();
        private UUID companyId;
        private Set<String> roles = new LinkedHashSet<>();
        private Set<String> capabilities = new LinkedHashSet<>();
        private String email = "test@nexlify.test";
        private String issuer = ISSUER;
        private Instant issuedAt = Instant.now();
        private Duration lifetime = Duration.ofMinutes(5);
        private boolean foreign;
        private final Map<String, Object> extra = new LinkedHashMap<>();
        private final Set<String> omitted = new LinkedHashSet<>();

        public Builder userId(UUID id) {
            this.userId = id;
            return this;
        }

        public Builder userId(String id) {
            return userId(id == null || id.isBlank() ? null : UUID.fromString(id.trim()));
        }

        public Builder companyId(UUID id) {
            this.companyId = id;
            return this;
        }

        public Builder companyId(String id) {
            return companyId(id == null || id.isBlank() ? null : UUID.fromString(id.trim()));
        }

        public Builder roles(String... roles) {
            return roles(Arrays.asList(roles));
        }

        public Builder roles(Collection<String> roles) {
            this.roles = roles == null ? new LinkedHashSet<>() : new LinkedHashSet<>(roles);
            return this;
        }

        public Builder capabilities(String... caps) {
            return capabilities(Arrays.asList(caps));
        }

        public Builder capabilities(Collection<String> caps) {
            this.capabilities = caps == null ? new LinkedHashSet<>() : new LinkedHashSet<>(caps);
            return this;
        }

        public Builder email(String email) {
            this.email = email;
            return this;
        }

        public Builder issuer(String issuer) {
            this.issuer = issuer;
            return this;
        }

        public Builder issuedAt(Instant at) {
            this.issuedAt = at;
            return this;
        }

        public Builder lifetime(Duration lifetime) {
            this.lifetime = lifetime;
            return this;
        }

        /** Expired 10 minutes ago (beyond the 60 s clock skew). */
        public Builder expired() {
            this.issuedAt = Instant.now().minus(Duration.ofMinutes(15));
            this.lifetime = Duration.ofMinutes(5);
            return this;
        }

        /** Signed with another RSA key under the same {@code kid}: a forged token. */
        public Builder signedWithForeignKey() {
            this.foreign = true;
            return this;
        }

        public Builder claim(String name, Object value) {
            extra.put(name, value);
            return this;
        }

        public Builder without(String claim) {
            omitted.add(claim);
            return this;
        }

        public String build() {
            JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                    .issuer(issuer)
                    .subject(UUID.nameUUIDFromBytes(String.valueOf(userId).getBytes(StandardCharsets.UTF_8)).toString())
                    .issuedAt(issuedAt)
                    .expiresAt(issuedAt.plus(lifetime))
                    .id(UUID.randomUUID().toString())
                    .claim("azp", "application-client")
                    .claim("typ", "Bearer");
            Map<String, Object> values = new LinkedHashMap<>();
            if (userId != null) {
                values.put(NexlifyClaims.USER_ID, userId.toString());
            }
            if (companyId != null) {
                values.put(NexlifyClaims.COMPANY_ID, companyId.toString());
            }
            values.put(NexlifyClaims.REALM_ACCESS, Map.of(NexlifyClaims.ROLES, List.copyOf(roles)));
            values.put(NexlifyClaims.CAPABILITIES, List.copyOf(capabilities));
            if (email != null) {
                values.put(NexlifyClaims.EMAIL, email);
            }
            values.putAll(extra);
            omitted.forEach(values::remove);
            values.forEach(claims::claim);
            JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(KEY_ID).type("JWT").build();
            return (foreign ? FOREIGN_ENCODER : ENCODER)
                    .encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
        }

        public String bearer() {
            return "Bearer " + build();
        }
    }

    // ------------------------------------------------------------------------------------------- key loading

    private static List<String> csv(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(",")).map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toList());
    }

    private static RSAKey rsaKey(String resource, String keyId) {
        try (InputStream in = Objects.requireNonNull(TestJwts.class.getClassLoader().getResourceAsStream(resource),
                resource)) {
            String pem = new String(in.readAllBytes(), StandardCharsets.US_ASCII)
                    .replaceAll("-----(BEGIN|END) PRIVATE KEY-----", "").replaceAll("\\s", "");
            KeyFactory factory = KeyFactory.getInstance("RSA");
            RSAPrivateCrtKey privateKey = (RSAPrivateCrtKey) factory.generatePrivate(
                    new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));
            RSAPublicKey publicKey = (RSAPublicKey) factory.generatePublic(
                    new RSAPublicKeySpec(privateKey.getModulus(), privateKey.getPublicExponent()));
            return new RSAKey.Builder(publicKey).privateKey(privateKey).keyID(keyId).build();
        } catch (IOException | GeneralSecurityException e) {
            throw new IllegalStateException("Cannot load test key " + resource, e);
        }
    }
}
