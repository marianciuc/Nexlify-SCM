package com.marianciuc.nexifly.users.auth;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.users.config.UsersProperties;
import com.marianciuc.nexifly.users.domain.AppUser;
import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.domain.KybStatus;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Password login, SSO code exchange, refresh with rotation, logout, session list (vault 31 §2, map §1.6). */
@Service
public class AuthService {

    /** Constant-time dummy check for unknown e-mails (no user enumeration by timing). */
    private static final String DUMMY_HASH = "$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.";

    private final AppUserRepository users;
    private final CompanyRepository companies;
    private final SessionStore sessions;
    private final PasswordEncoder encoder;
    private final KeycloakClient keycloak;
    private final UsersProperties props;
    private final Clock clock;

    public AuthService(AppUserRepository users, CompanyRepository companies, SessionStore sessions,
                       PasswordEncoder encoder, KeycloakClient keycloak, UsersProperties props, Clock clock) {
        this.users = users;
        this.companies = companies;
        this.sessions = sessions;
        this.encoder = encoder;
        this.keycloak = keycloak;
        this.props = props;
        this.clock = clock;
    }

    @Transactional
    public TokenResponse login(String email, String password, String device) {
        Optional<AppUser> found = email == null ? Optional.empty() : users.findByEmailIgnoreCase(email.trim());
        String hash = found.map(AppUser::getPasswordHash).filter(h -> h != null && !h.isBlank()).orElse(DUMMY_HASH);
        boolean matches = encoder.matches(password == null ? "" : password, hash);
        if (found.isEmpty() || !matches || found.get().getPasswordHash() == null) {
            throw invalidCredentials();
        }
        return start(found.get(), device, null, null);
    }

    @Transactional
    public TokenResponse exchangeCode(String code, String redirectUri, String codeVerifier, String device) {
        KeycloakClient.SsoIdentity sso = keycloak.exchangeCode(code, redirectUri, codeVerifier);
        AppUser user = users.findByEmailIgnoreCase(sso.email().trim().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new DomainException("AUTH_USER_NOT_PROVISIONED", HttpStatus.UNAUTHORIZED,
                        "No Nexlify account for this Keycloak user"));
        return start(user, device, sso.accessToken(), sso.refreshToken());
    }

    @Transactional(readOnly = true)
    public TokenResponse refresh(String refreshToken) {
        SessionStore.RefreshData rd = sessions.consumeRefresh(refreshToken)
                .orElseThrow(() -> new DomainException("AUTH_REFRESH_INVALID", HttpStatus.UNAUTHORIZED,
                        "Refresh token is invalid or expired"));
        AppUser user = users.findById(rd.userId()).orElseThrow(this::invalidCredentials);
        ensureActive(user);
        // Identity is rebuilt from the database: role / capability changes take effect on refresh.
        SessionStore.Issued issued = sessions.issue(identity(user, rd.device(), null), rd.sessionId(), rd.createdAt(),
                rd.keycloakRefreshToken());
        return response(issued);
    }

    public void logout(String accessToken) {
        if (accessToken != null) {
            // Ends the Keycloak SSO session too, so the next SSO login asks for credentials again.
            sessions.revokeByAccessToken(accessToken).ifPresent(keycloak::logout);
        }
    }

    public AuthUser me(String accessToken, UUID userId) {
        return sessions.byAccessToken(accessToken).map(SessionData::toUser)
                .orElseGet(() -> identity(users.findById(userId).orElseThrow(() -> new NotFoundException("User not found")),
                        null, null).toUser());
    }

    public List<UserSessionDto> sessionsOf(UUID userId, String currentAccessToken) {
        String currentSession = sessions.byAccessToken(currentAccessToken).map(SessionData::sessionId).orElse(null);
        List<UserSessionDto> out = new ArrayList<>();
        sessions.sessions(userId).stream()
                .sorted(Comparator.comparing(SessionStore.RefreshData::createdAt).reversed())
                .forEach(s -> out.add(UserSessionDto.of(s, s.sessionId().equals(currentSession))));
        return out;
    }

    /** Session identity of a user; capabilities only while the company is verified and not blocked (vault 46). */
    public SessionData identity(AppUser user, String device, String keycloakJwt) {
        Company company = user.getCompanyId() == null ? null : companies.findById(user.getCompanyId()).orElse(null);
        List<String> caps = company != null && !company.isBlocked()
                && (company.getStatus() == KybStatus.VERIFIED || company.getStatus() == KybStatus.REVERIFICATION_DUE)
                ? List.copyOf(company.getCapabilities()) : List.of();
        return new SessionData(null, user.getId(), user.getEmail(), nz(user.getFirstName()), nz(user.getLastName()),
                user.getCompanyId(), company == null ? null : company.getName(), List.copyOf(user.getRoles()), caps,
                props.defaultScopes(), "development", keycloakJwt, device, null);
    }

    private TokenResponse start(AppUser user, String device, String keycloakJwt, String keycloakRefresh) {
        ensureActive(user);
        user.setLastLoginAt(clock.instant());
        users.save(user);
        return response(sessions.issue(identity(user, device, keycloakJwt), null, Instant.now(clock), keycloakRefresh));
    }

    private TokenResponse response(SessionStore.Issued issued) {
        return new TokenResponse(issued.accessToken(), issued.refreshToken(), props.accessTtl().toSeconds(), "Bearer",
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

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
