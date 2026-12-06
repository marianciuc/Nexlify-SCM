package com.marianciuc.nexifly.users.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.security.JwtCurrentUserConverter;
import com.marianciuc.nexifly.users.config.UsersProperties;
import com.marianciuc.nexifly.users.domain.AppUser;
import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import com.marianciuc.nexifly.users.subscription.SubscriptionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;

/**
 * Phantom Token sessions over Keycloak tokens (ADR-005, vault 31 §2): password login (Keycloak direct grant, only
 * with {@code nexlify.auth.password-login.enabled}), SSO code exchange, refresh with rotation of the opaque pair and
 * of the Keycloak tokens, logout, session list. The Keycloak access JWT is verified with the service's
 * {@link JwtDecoder} and must carry the identity of the database (users is the source of truth); a stale token
 * triggers a Keycloak sync and one refresh, otherwise the login fails with 503.
 *
 * <p>Login, code exchange and refresh are deliberately <b>not</b> {@code @Transactional}: they wait on Keycloak
 * (password grant = PBKDF2 hashing, hundreds of ms to seconds under load) and an enclosing transaction held a pooled
 * DB connection for that whole time. A burst of logins then drained the 10-connection pool and every other users
 * endpoint (e.g. {@code GET /companies/{id}/locations} on the checkout path) waited up to the 30 s pool timeout
 * (PERF-API, NFR-001). The DB work is plain reads ({@code roles} is a column, nothing lazy) plus the bulk
 * {@link LoginStamps#touch} in its own transaction, so each repository call runs in its own short transaction.
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    /** The opaque access token dies this long before the JWT it maps to. */
    private static final Duration JWT_MARGIN = Duration.ofSeconds(5);

    private final AppUserRepository users;
    private final CompanyRepository companies;
    private final SessionStore sessions;
    private final KeycloakClient keycloak;
    private final KeycloakSync keycloakSync;
    private final JwtDecoder jwtDecoder;
    private final UsersProperties props;
    private final Clock clock;
    private final boolean passwordLoginEnabled;
    private final LoginStamps loginStamps;
    private final SubscriptionService subscriptions;

    public AuthService(AppUserRepository users, CompanyRepository companies, SessionStore sessions,
                       KeycloakClient keycloak, KeycloakSync keycloakSync, JwtDecoder jwtDecoder, UsersProperties props,
                       Clock clock, @Value("${nexlify.auth.password-login.enabled:false}") boolean passwordLoginEnabled,
                       LoginStamps loginStamps, SubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
        this.users = users;
        this.companies = companies;
        this.sessions = sessions;
        this.keycloak = keycloak;
        this.keycloakSync = keycloakSync;
        this.jwtDecoder = jwtDecoder;
        this.props = props;
        this.clock = clock;
        this.passwordLoginEnabled = passwordLoginEnabled;
        this.loginStamps = loginStamps;
    }

    /** Verified Keycloak tokens of a session. */
    record Verified(KeycloakClient.KeycloakTokens tokens, Jwt jwt) {
    }

    public TokenResponse login(String email, String password, String device) {
        if (!passwordLoginEnabled) {
            throw new DomainException("AUTH_PASSWORD_LOGIN_DISABLED", HttpStatus.NOT_FOUND,
                    "Password login is disabled, use single sign-on");
        }
        if (email == null || email.isBlank() || password == null || password.isEmpty()) {
            throw invalidCredentials();
        }
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        KeycloakClient.KeycloakTokens tokens = keycloak.passwordGrant(normalized, password);
        AppUser user = users.findByEmailIgnoreCase(normalized).orElse(null);
        if (user == null) {
            keycloak.logout(tokens.refreshToken());
            throw invalidCredentials();
        }
        return start(user, device, tokens);
    }

    public TokenResponse exchangeCode(String code, String redirectUri, String codeVerifier, String nonce, String device) {
        KeycloakClient.SsoIdentity sso = keycloak.exchangeCode(code, redirectUri, codeVerifier, nonce);
        AppUser user = users.findByEmailIgnoreCase(sso.email().trim().toLowerCase(Locale.ROOT)).orElse(null);
        if (user == null) {
            keycloak.logout(sso.refreshToken());
            throw new DomainException("AUTH_USER_NOT_PROVISIONED", HttpStatus.UNAUTHORIZED,
                    "No Nexlify account for this Keycloak user");
        }
        return start(user, device, sso.tokens());
    }

    /**
     * Rotates the opaque pair. A transient identity failure (503 AUTH_IDENTITY_SYNC_FAILED / SSO_UNAVAILABLE, e.g.
     * right after a plan change while Keycloak is being re-synced) does NOT end the session: the old opaque access
     * token stays valid and the same opaque refresh token is put back with the newest valid Keycloak refresh token,
     * so the next refresh simply retries. Any other failure consumes the pair as before.
     *
     * <p>Revocation always wins over an in-flight refresh: the restore re-checks the user and the company and is an
     * atomic no-op once {@code revokeAll} / logout bumped the revocation epoch (then 401), and a pair issued while a
     * revocation ran is discarded (see {@link SessionStore#unchangedSince}).
     */
    public TokenResponse refresh(String refreshToken) {
        SessionStore.Taken taken = sessions.takeRefresh(refreshToken)
                .orElseThrow(AuthService::refreshInvalid);
        SessionStore.RefreshData rd = taken.data();
        Verified v;
        AppUser user;
        String[] latestKeycloakRefresh = {rd.keycloakRefreshToken()};
        try {
            if (rd.keycloakRefreshToken() == null || rd.keycloakRefreshToken().isBlank()) {
                throw refreshInvalid();
            }
            user = users.findById(rd.userId()).orElseThrow(this::invalidCredentials);
            ensureActive(user);
            // Keycloak rotates its refresh token; identity is rebuilt from the database, so role / capability changes
            // take effect on refresh (a stale JWT is re-synced in verified()).
            KeycloakClient.KeycloakTokens rotated = keycloak.refresh(rd.keycloakRefreshToken());
            latestKeycloakRefresh[0] = rotated.refreshToken();
            v = verified(user, rotated, latestKeycloakRefresh);
        } catch (DomainException e) {
            if (e.getHttpStatus() == HttpStatus.SERVICE_UNAVAILABLE && latestKeycloakRefresh[0] != null) {
                keepForRetry(taken, latestKeycloakRefresh[0], e);
            } else {
                sessions.release(taken);
            }
            throw e;
        } catch (RuntimeException e) {
            sessions.release(taken);
            throw e;
        }
        sessions.release(taken);
        Duration ttl = accessTtl(v.jwt());
        SessionStore.Issued issued = sessions.issue(identity(user, rd.device(), v), rd.sessionId(), rd.createdAt(),
                v.tokens().refreshToken(), ttl);
        if (!sessions.unchangedSince(taken)) {
            // revoked (logout, deactivation, company block) while this refresh was in flight
            sessions.discard(issued, rd.userId());
            throw refreshInvalid();
        }
        return response(issued, ttl);
    }

    /**
     * Puts the session back after a transient failure, unless the user or the company was meanwhile deactivated /
     * blocked or the session revoked: then the pair is gone and the client gets 401 (sign in again).
     */
    private void keepForRetry(SessionStore.Taken taken, String keycloakRefresh, DomainException cause) {
        SessionStore.RefreshData rd = taken.data();
        AppUser fresh = users.findById(rd.userId()).orElse(null);
        boolean active = fresh != null && !AppUser.DEACTIVATED.equals(fresh.getStatus()) && !fresh.isDeleted()
                && !AppUser.INVITED.equals(fresh.getStatus());
        boolean blocked = fresh != null && fresh.getCompanyId() != null
                && companies.findById(fresh.getCompanyId()).map(Company::isBlocked).orElse(true);
        if (!active || blocked) {
            sessions.release(taken);
            throw refreshInvalid();
        }
        boolean restored = sessions.restoreRefresh(taken, new SessionStore.RefreshData(rd.sessionId(), rd.userId(),
                rd.accessToken(), rd.device(), rd.createdAt(), keycloakRefresh, rd.keycloakSessionId()));
        if (!restored) {
            log.info("Refresh of session {} failed ({}) after a revocation, session not restored", rd.sessionId(),
                    cause.getCode());
            throw refreshInvalid();
        }
        log.warn("Refresh of session {} failed transiently ({}), session kept for a retry", rd.sessionId(),
                cause.getCode());
    }

    /**
     * Logout of the session the caller's JWT belongs to (the gateway forwards the session's JWT, its {@code sid}
     * identifies the session). Also ends the Keycloak session, so the next SSO login asks for credentials again.
     */
    public void logout(CurrentUser caller, Jwt jwt) {
        if (caller == null || jwt == null) {
            return;
        }
        sessions.revokeByKeycloakSession(caller.userId(), jwt.getClaimAsString("sid")).ifPresent(keycloak::logout);
    }

    @Transactional(readOnly = true)
    public AuthUser me(UUID userId) {
        AppUser user = users.findById(userId).orElseThrow(() -> new NotFoundException("User not found"));
        return identity(user, null, null).toUser();
    }

    public List<UserSessionDto> sessionsOf(UUID userId, String currentKeycloakSessionId) {
        List<UserSessionDto> out = new ArrayList<>();
        sessions.sessions(userId).stream()
                .sorted(Comparator.comparing(SessionStore.RefreshData::createdAt).reversed())
                .forEach(s -> out.add(UserSessionDto.of(s, currentKeycloakSessionId != null
                        && currentKeycloakSessionId.equals(s.keycloakSessionId()))));
        return out;
    }

    /** Session identity of a user; capabilities only while the company is verified and not blocked (vault 46). */
    SessionData identity(AppUser user, String device, Verified verified) {
        Company company = user.getCompanyId() == null ? null : companies.findById(user.getCompanyId()).orElse(null);
        return new SessionData(null, user.getId(), user.getEmail(), nz(user.getFirstName()), nz(user.getLastName()),
                user.getCompanyId(), company == null ? null : company.getName(), List.copyOf(user.getRoles()),
                CompanyCapabilities.effective(company, company != null && subscriptions.marketEnabled(company.getId())), props.defaultScopes(), "development",
                verified == null ? null : verified.tokens().accessToken(), device, null,
                verified == null ? null : verified.jwt().getClaimAsString("sid"));
    }

    private TokenResponse start(AppUser user, String device, KeycloakClient.KeycloakTokens tokens) {
        try {
            ensureActive(user);
        } catch (DomainException e) {
            keycloak.logout(tokens.refreshToken());
            throw e;
        }
        Verified v = verified(user, tokens);
        loginStamps.touch(user.getId(), clock.instant());
        Duration ttl = accessTtl(v.jwt());
        return response(sessions.issue(identity(user, device, v), null, Instant.now(clock), v.tokens().refreshToken(),
                ttl), ttl);
    }

    /**
     * Verifies the Keycloak access JWT and checks that its claims carry the database identity. A mismatch (sync
     * missed, e.g. Keycloak was down) is healed here: sync the user, refresh once, check again.
     */
    Verified verified(AppUser user, KeycloakClient.KeycloakTokens tokens) {
        return verified(user, tokens, null);
    }

    /**
     * {@code latest != null} = refresh path: the Keycloak session is kept on failure (no logout) and
     * {@code latest[0]} always holds the newest Keycloak refresh token still valid, so the caller can keep the
     * session for a retry.
     */
    private Verified verified(AppUser user, KeycloakClient.KeycloakTokens tokens, String[] latest) {
        SessionData expected = identity(user, null, null);
        Jwt jwt = decode(tokens.accessToken());
        if (matches(jwt, expected)) {
            return new Verified(tokens, jwt);
        }
        log.warn("Keycloak claims of {} ({}) do not match the database, syncing", user.getEmail(), user.getId());
        try {
            keycloakSync.syncUser(user);
            tokens = keycloak.refresh(tokens.refreshToken());
            if (latest != null) {
                latest[0] = tokens.refreshToken();
            }
        } catch (RestClientException | IllegalStateException e) {
            log.error("Keycloak sync of {} failed during login: {}", user.getId(), e.getMessage());
            throw identityOutOfSync();
        }
        jwt = decode(tokens.accessToken());
        if (!matches(jwt, expected)) {
            log.error("Keycloak claims of {} still do not match after sync: {}", user.getId(), jwt.getClaims());
            if (latest == null) {
                keycloak.logout(tokens.refreshToken());
            }
            throw identityOutOfSync();
        }
        return new Verified(tokens, jwt);
    }

    private Jwt decode(String accessToken) {
        try {
            return jwtDecoder.decode(accessToken);
        } catch (JwtException e) {
            log.error("Keycloak issued an access token this service cannot verify: {}", e.getMessage());
            throw new DomainException("SSO_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE,
                    "Identity provider token could not be verified");
        }
    }

    static boolean matches(Jwt jwt, SessionData expected) {
        CurrentUser claims;
        try {
            claims = JwtCurrentUserConverter.toUser(jwt);
        } catch (RuntimeException e) {
            return false;
        }
        return claims.userId().equals(expected.userId())
                && Objects.equals(claims.companyId(), expected.companyId())
                && claims.roles().equals(new HashSet<>(expected.roles()))
                && claims.capabilities().equals(new HashSet<>(expected.companyCapabilities()));
    }

    /** Opaque access lifetime: the configured TTL, but never beyond the JWT's {@code exp}. */
    private Duration accessTtl(Jwt jwt) {
        Duration ttl = props.accessTtl();
        if (jwt.getExpiresAt() != null) {
            Duration left = Duration.between(clock.instant(), jwt.getExpiresAt()).minus(JWT_MARGIN);
            if (left.compareTo(ttl) < 0) {
                ttl = left;
            }
        }
        return ttl.compareTo(Duration.ofSeconds(1)) < 0 ? Duration.ofSeconds(1) : ttl;
    }

    private static TokenResponse response(SessionStore.Issued issued, Duration ttl) {
        return new TokenResponse(issued.accessToken(), issued.refreshToken(), ttl.toSeconds(), "Bearer",
                issued.session().toUser());
    }

    private void ensureActive(AppUser user) {
        if (AppUser.DEACTIVATED.equals(user.getStatus()) || user.isDeleted()) {
            throw new DomainException("ACCOUNT_DEACTIVATED", HttpStatus.FORBIDDEN, "The account is deactivated");
        }
        if (AppUser.INVITED.equals(user.getStatus())) {
            throw invalidCredentials();
        }
    }

    private DomainException invalidCredentials() {
        return new DomainException("AUTH_INVALID_CREDENTIALS", HttpStatus.UNAUTHORIZED, "Invalid e-mail or password");
    }

    private static DomainException refreshInvalid() {
        return new DomainException("AUTH_REFRESH_INVALID", HttpStatus.UNAUTHORIZED, "Refresh token is invalid or expired");
    }

    private static DomainException identityOutOfSync() {
        return new DomainException("AUTH_IDENTITY_SYNC_FAILED", HttpStatus.SERVICE_UNAVAILABLE,
                "The identity provider is out of sync, please try again shortly");
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
