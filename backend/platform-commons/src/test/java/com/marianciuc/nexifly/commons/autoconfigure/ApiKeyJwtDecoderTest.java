package com.marianciuc.nexifly.commons.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.security.IssuerRoutingJwtDecoder;
import com.marianciuc.nexifly.commons.security.JwtCurrentUserConverter;
import com.marianciuc.nexifly.commons.security.JwtSecurityProperties;
import com.marianciuc.nexifly.commons.security.NexlifyClaims;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/** WS-0b: the second trusted issuer (the gateway's API-key tokens) and the issuer routing. */
class ApiKeyJwtDecoderTest {

    static final UUID CONNECTION = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
    static final UUID COMPANY = UUID.fromString("00000000-0000-0000-0000-000000000020");
    static KeyPair gatewayKey;
    static KeyPair foreignKey;
    static JwtDecoder routing;

    @BeforeAll
    static void keys() throws Exception {
        gatewayKey = ec();
        foreignKey = ec();
        String pub = Base64.getEncoder().encodeToString(gatewayKey.getPublic().getEncoded());
        JwtDecoder apiKey = NexlifyJwtAutoConfiguration.apiKeyDecoder(new JwtSecurityProperties(null, null, pub));
        routing = new IssuerRoutingJwtDecoder(TestJwts.decoder(), Map.of(NexlifyClaims.API_KEY_ISSUER, apiKey));
    }

    static KeyPair ec() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }

    static String apiKeyToken(KeyPair signer, String issuer, Instant exp) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(issuer).subject(CONNECTION.toString())
                .issueTime(new Date()).expirationTime(Date.from(exp))
                .claim(NexlifyClaims.USER_ID, CONNECTION.toString()).claim(NexlifyClaims.COMPANY_ID, COMPANY.toString())
                .claim(NexlifyClaims.REALM_ACCESS, Map.of("roles", List.of("INTEGRATION_CLIENT")))
                .claim(NexlifyClaims.CAPABILITIES, List.of("SELL")).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.ES256), claims);
        jwt.sign(new ECDSASigner((ECPrivateKey) signer.getPrivate()));
        return jwt.serialize();
    }

    @Test
    void gatewayTokenIsAcceptedAndMapsToAnIntegrationClient() throws Exception {
        Jwt jwt = routing.decode(apiKeyToken(gatewayKey, NexlifyClaims.API_KEY_ISSUER, Instant.now().plusSeconds(60)));
        var user = JwtCurrentUserConverter.toUser(jwt);
        assertThat(user.userId()).isEqualTo(CONNECTION);
        assertThat(user.companyId()).isEqualTo(COMPANY);
        assertThat(user.roles()).containsExactly("INTEGRATION_CLIENT");
        assertThat(user.capabilities()).containsExactly("SELL");
    }

    @Test
    void tokenSignedByAnotherKeyIsRejected() throws Exception {
        String forged = apiKeyToken(foreignKey, NexlifyClaims.API_KEY_ISSUER, Instant.now().plusSeconds(60));
        assertThatThrownBy(() -> routing.decode(forged)).isInstanceOf(BadJwtException.class);
    }

    @Test
    void expiredTokenIsRejected() throws Exception {
        String old = apiKeyToken(gatewayKey, NexlifyClaims.API_KEY_ISSUER, Instant.now().minusSeconds(600));
        assertThatThrownBy(() -> routing.decode(old)).isInstanceOf(BadJwtException.class);
    }

    @Test
    void gatewayKeyCannotImpersonateKeycloak() throws Exception {
        String asKeycloak = apiKeyToken(gatewayKey, JwtSecurityProperties.DEFAULT_ISSUER, Instant.now().plusSeconds(60));
        assertThatThrownBy(() -> routing.decode(asKeycloak)).isInstanceOf(BadJwtException.class);
    }

    @Test
    void keycloakTokensStillWork() {
        Jwt jwt = routing.decode(TestJwts.token(UUID.randomUUID(), COMPANY, List.of("COMPANY_ADMIN"), List.of("BUY")));
        assertThat(JwtCurrentUserConverter.toUser(jwt).roles()).containsExactly("COMPANY_ADMIN");
    }

    @Test
    void garbageIsRejected() {
        assertThatThrownBy(() -> routing.decode("not-a-jwt")).isInstanceOf(BadJwtException.class);
    }

    @Test
    void invalidConfiguredKeyFailsFast() {
        assertThatThrownBy(() -> NexlifyJwtAutoConfiguration.apiKeyDecoder(new JwtSecurityProperties(null, null, "AAAA")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void blankKeyMeansDisabled() {
        assertThat(new JwtSecurityProperties(null, null, "  ").apiKeyPublicKey()).isNull();
    }
}
