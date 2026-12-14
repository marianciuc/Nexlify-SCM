package com.marianciuc.nexifly.gateway.apikey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;

import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

class ApiKeyTokenSignerTest {

    @Test
    void signsAnEs256TokenWithTheTenantOfTheEntryAndTheConfiguredLifetime() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair kp = g.generateKeyPair();
        Instant now = Instant.parse("2026-12-14T10:00:00Z");
        ApiKeyTokenSigner signer = new ApiKeyTokenSigner(
                new ApiKeyProperties(Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded()), Duration.ofSeconds(30)),
                Clock.fixed(now, ZoneOffset.UTC));

        SignedJWT jwt = SignedJWT.parse(signer.sign(new ApiKeyEntry("c1", "co1", "ERP", List.of("OFFERS"),
                List.of("SELL", "BUY"), 600, true), "h1"));

        assertThat(jwt.getHeader().getAlgorithm().getName()).isEqualTo("ES256");
        assertThat(jwt.verify(new ECDSAVerifier((ECPublicKey) kp.getPublic()))).isTrue();
        assertThat(jwt.getJWTClaimsSet().getExpirationTime().toInstant()).isEqualTo(now.plusSeconds(30));
        assertThat(jwt.getJWTClaimsSet().getStringListClaim("capabilities")).containsExactly("SELL", "BUY");
        assertThat(jwt.getJWTClaimsSet().getJWTID()).isNotBlank();
        assertThat(jwt.getJWTClaimsSet().getStringClaim(ApiKeyTokenSigner.KEY_HASH_CLAIM)).isEqualTo("h1");
    }

    @Test
    void aWrongKeyFailsFast() {
        assertThatThrownBy(() -> new ApiKeyTokenSigner(new ApiKeyProperties("AAAA", Duration.ofSeconds(60)), Clock.systemUTC()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void extractsTheKeyFromTheSchemeOrTheHeaderButNeverFromABearer() {
        assertThat(ApiKeyAuthGlobalFilter.extract(h("Authorization", "ApiKey nx_live_x"))).contains("nx_live_x");
        assertThat(ApiKeyAuthGlobalFilter.extract(h("Authorization", "apikey  nx_live_x "))).contains("nx_live_x");
        assertThat(ApiKeyAuthGlobalFilter.extract(h("X-Api-Key", " nx_live_y "))).contains("nx_live_y");
        assertThat(ApiKeyAuthGlobalFilter.extract(h("Authorization", "Bearer opq_acc_1"))).isEmpty();
        assertThat(ApiKeyAuthGlobalFilter.extract(h("Authorization", "ApiKey "))).isEmpty();
        HttpHeaders both = h("Authorization", "Bearer opq_acc_1");
        both.add("X-Api-Key", "nx_live_z");
        assertThat(ApiKeyAuthGlobalFilter.extract(both)).isEmpty();
        assertThat(ApiKeyAuthGlobalFilter.extract(new HttpHeaders())).isEmpty();
    }

    @Test
    void sha256IsHexOfTheWholeKey() {
        assertThat(ApiKeyAuthGlobalFilter.sha256("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    private static HttpHeaders h(String name, String value) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(name, value);
        return headers;
    }
}
