package com.marianciuc.nexifly.users.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.users.config.UsersProperties;
import com.marianciuc.nexifly.users.domain.AppUser;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import com.marianciuc.nexifly.users.subscription.SubscriptionService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.client.RestClientException;

/**
 * WS-0 F6: a refresh that fails transiently on the identity sync (503, e.g. right after a plan change) must not end
 * the session: the opaque refresh token is put back with the newest valid Keycloak refresh token, the old access
 * token is not dropped and the Keycloak session is not logged out; other failures still consume the pair.
 */
class AuthServiceRefreshTest {

    private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
    private static final String OPAQUE_REFRESH = SessionStore.REFRESH_PREFIX + "abc";
    private static final String OPAQUE_ACCESS = SessionStore.ACCESS_PREFIX + "old";

    private final AppUserRepository users = mock(AppUserRepository.class);
    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final SessionStore sessions = mock(SessionStore.class);
    private final KeycloakClient keycloak = mock(KeycloakClient.class);
    private final KeycloakSync keycloakSync = mock(KeycloakSync.class);
    private final JwtDecoder decoder = mock(JwtDecoder.class);
    private final UsersProperties props = mock(UsersProperties.class);
    private final AuthService auth = new AuthService(users, companies, sessions, keycloak, keycloakSync, decoder, props,
            Clock.fixed(NOW, ZoneOffset.UTC), false, mock(LoginStamps.class), mock(SubscriptionService.class));

    private final AppUser user = new AppUser();
    private final SessionStore.RefreshData rd;

    AuthServiceRefreshTest() {
        user.setId(UUID.randomUUID());
        user.setEmail("jan@firma.pl");
        user.setRoles(Set.of("COMPANY_ADMIN"));
        rd = new SessionStore.RefreshData("sess-1", user.getId(), OPAQUE_ACCESS, "Chrome", NOW.minusSeconds(600),
                "kc-refresh-0", "kc-sid");
        when(sessions.takeRefresh(OPAQUE_REFRESH)).thenReturn(Optional.of(rd));
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        // claims that never match the database identity (stale JWT after a plan change)
        when(decoder.decode(anyString())).thenReturn(Jwt.withTokenValue("jwt").header("alg", "none")
                .subject(UUID.randomUUID().toString()).issuedAt(NOW).expiresAt(NOW.plusSeconds(300)).build());
    }

    @Test
    void syncStillMismatched_keepsSession_withNewestKeycloakToken_andNoLogout() {
        when(keycloak.refresh("kc-refresh-0")).thenReturn(new KeycloakClient.KeycloakTokens("a1", "kc-refresh-1", 300));
        when(keycloak.refresh("kc-refresh-1")).thenReturn(new KeycloakClient.KeycloakTokens("a2", "kc-refresh-2", 300));

        assertThatThrownBy(() -> auth.refresh(OPAQUE_REFRESH)).isInstanceOfSatisfying(DomainException.class, e -> {
            assertThat(e.getCode()).isEqualTo("AUTH_IDENTITY_SYNC_FAILED");
            assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        });

        ArgumentCaptor<SessionStore.RefreshData> kept = ArgumentCaptor.forClass(SessionStore.RefreshData.class);
        verify(sessions).restoreRefresh(eq(OPAQUE_REFRESH), kept.capture());
        assertThat(kept.getValue().keycloakRefreshToken()).isEqualTo("kc-refresh-2");
        assertThat(kept.getValue().accessToken()).isEqualTo(OPAQUE_ACCESS);
        assertThat(kept.getValue().sessionId()).isEqualTo("sess-1");
        verify(sessions, never()).dropAccess(any());
        verify(keycloak, never()).logout(any());
    }

    @Test
    void syncCallFails_keepsSession_withTheFirstRotatedToken() {
        when(keycloak.refresh("kc-refresh-0")).thenReturn(new KeycloakClient.KeycloakTokens("a1", "kc-refresh-1", 300));
        doThrow(new RestClientException("keycloak admin down")).when(keycloakSync).syncUser(user);

        assertThatThrownBy(() -> auth.refresh(OPAQUE_REFRESH)).isInstanceOf(DomainException.class);

        ArgumentCaptor<SessionStore.RefreshData> kept = ArgumentCaptor.forClass(SessionStore.RefreshData.class);
        verify(sessions).restoreRefresh(eq(OPAQUE_REFRESH), kept.capture());
        assertThat(kept.getValue().keycloakRefreshToken()).isEqualTo("kc-refresh-1");
        verify(sessions, never()).dropAccess(any());
    }

    @Test
    void invalidKeycloakRefresh_consumesThePair() {
        when(keycloak.refresh("kc-refresh-0")).thenThrow(new DomainException("AUTH_REFRESH_INVALID",
                HttpStatus.UNAUTHORIZED, "Refresh token is invalid or expired"));

        assertThatThrownBy(() -> auth.refresh(OPAQUE_REFRESH)).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.getCode()).isEqualTo("AUTH_REFRESH_INVALID"));

        verify(sessions).dropAccess(OPAQUE_ACCESS);
        verify(sessions, never()).restoreRefresh(any(), any());
    }

    @Test
    void unknownRefreshToken_is401() {
        when(sessions.takeRefresh("opq_ref_unknown")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> auth.refresh("opq_ref_unknown")).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.getCode()).isEqualTo("AUTH_REFRESH_INVALID"));
        verify(sessions, never()).restoreRefresh(any(), any());
    }
}
