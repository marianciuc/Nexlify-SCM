package com.marianciuc.nexifly.integration.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.plan.Entitlements;
import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.commons.security.GatewayAuthenticationToken;
import com.marianciuc.nexifly.integration.plan.EntitlementsProjection;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

/** WS-0b: the service re-checks connection and plan for API-key callers, whatever the gateway did. */
class ApiKeyCallGuardTest {

    static final UUID COMPANY = UUID.fromString("00000000-0000-0000-0000-000000000020");
    static final UUID OTHER = UUID.fromString("00000000-0000-0000-0000-000000000030");

    ConnectionRepository connections = mock(ConnectionRepository.class);
    EntitlementsProjection projection = mock(EntitlementsProjection.class);
    static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    ApiKeyCallGuard guard = new ApiKeyCallGuard(connections, projection, Clock.fixed(NOW, ZoneOffset.UTC));
    String usedHash = "H_CURRENT";
    UUID connectionId = UUID.randomUUID();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    void caller(UUID userId, UUID company, String... roles) {
        // the real principal type built by JwtCurrentUserConverter: credentials are the token string, the claims sit in jwt()
        SecurityContextHolder.getContext().setAuthentication(new GatewayAuthenticationToken(
                new CurrentUser(userId, company, Set.of(roles), Set.of("SELL")), List.of(),
                Jwt.withTokenValue("t").header("alg", "ES256").claim(ApiKeyCallGuard.KEY_HASH_CLAIM, usedHash).build()));
    }

    ConnectionEn connection(UUID company, String status) {
        ConnectionEn c = new ConnectionEn();
        c.setId(connectionId);
        c.setCompanyId(company);
        c.setStatus(status);
        c.setKeyHash("H_CURRENT");
        when(connections.findById(connectionId)).thenReturn(Optional.of(c));
        return c;
    }

    void plan(boolean api) {
        when(projection.forCompany(COMPANY)).thenReturn(api
                ? new EntitlementsPayload(COMPANY, 1, "MAGAZYN_PRO", List.of(), List.of("API"), null, 10, null)
                        .toEntitlements()
                : Entitlements.startDefaults());
    }

    @Test
    void activeKeyOnProPasses() {
        caller(connectionId, COMPANY, "INTEGRATION_CLIENT");
        connection(COMPANY, ConnectionEn.ACTIVE);
        plan(true);
        assertThat(guard.preHandle(null, null, null)).isTrue();
    }

    @Test
    void revokedConnectionIs401() {
        caller(connectionId, COMPANY, "INTEGRATION_CLIENT");
        connection(COMPANY, ConnectionEn.REVOKED);
        plan(true);
        assertThatThrownBy(() -> guard.preHandle(null, null, null)).isInstanceOf(DomainException.class)
                .extracting("code").isEqualTo("API_KEY_INVALID");
    }

    @Test
    void unknownConnectionAndForeignCompanyAre401() {
        caller(connectionId, COMPANY, "INTEGRATION_CLIENT");
        when(connections.findById(connectionId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> guard.check()).extracting("code").isEqualTo("API_KEY_INVALID");

        connection(OTHER, ConnectionEn.ACTIVE);
        assertThatThrownBy(() -> guard.check()).extracting("code").isEqualTo("API_KEY_INVALID");
    }

    @Test
    void companyWithoutTheApiFeatureIs402() {
        caller(connectionId, COMPANY, "INTEGRATION_CLIENT");
        connection(COMPANY, ConnectionEn.ACTIVE);
        plan(false);
        assertThatThrownBy(() -> guard.check()).extracting("code").isEqualTo("FEATURE_NOT_IN_PLAN");
    }

    @Test
    void browserAdminAndAnonymousCallsAreNotTouched() {
        caller(UUID.randomUUID(), COMPANY, "COMPANY_ADMIN");
        assertThatCode(() -> guard.check()).doesNotThrowAnyException();
        caller(UUID.randomUUID(), COMPANY, "INTEGRATION_CLIENT", "COMPANY_ADMIN");
        assertThatCode(() -> guard.check()).doesNotThrowAnyException();
        SecurityContextHolder.clearContext();
        assertThatCode(() -> guard.check()).doesNotThrowAnyException();
    }

    @Test
    void rotatedOutKeyRevivedByAStaleRegistryEntryIs401() {
        usedHash = "H_OLD";
        caller(connectionId, COMPANY, "INTEGRATION_CLIENT");
        ConnectionEn c = connection(COMPANY, ConnectionEn.ACTIVE);
        c.setPreviousKeyHash("H_OLD");
        c.setPreviousKeyExpiresAt(NOW.minusSeconds(1));
        plan(true);
        assertThatThrownBy(() -> guard.preHandle(null, null, null)).isInstanceOf(DomainException.class)
                .extracting("code").isEqualTo("API_KEY_INVALID");
    }

    @Test
    void previousKeyPassesDuringTheGracePeriod() {
        usedHash = "H_OLD";
        caller(connectionId, COMPANY, "INTEGRATION_CLIENT");
        ConnectionEn c = connection(COMPANY, ConnectionEn.ACTIVE);
        c.setPreviousKeyHash("H_OLD");
        c.setPreviousKeyExpiresAt(NOW.plusSeconds(60));
        plan(true);
        assertThat(guard.preHandle(null, null, null)).isTrue();
    }

    @Test
    void tokenWithoutKeyBindingIs401() {
        usedHash = null;
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new CurrentUser(connectionId, COMPANY, Set.of("INTEGRATION_CLIENT"), Set.of("SELL")), null, List.of()));
        connection(COMPANY, ConnectionEn.ACTIVE);
        plan(true);
        assertThatThrownBy(() -> guard.preHandle(null, null, null)).isInstanceOf(DomainException.class)
                .extracting("code").isEqualTo("API_KEY_INVALID");
    }
}
