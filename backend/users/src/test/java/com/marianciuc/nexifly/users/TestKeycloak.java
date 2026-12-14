package com.marianciuc.nexifly.users;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.users.auth.CompanyCapabilities;
import com.marianciuc.nexifly.users.auth.KeycloakAdminClient;
import com.marianciuc.nexifly.users.auth.KeycloakClient;
import com.marianciuc.nexifly.users.config.UsersProperties;
import com.marianciuc.nexifly.users.domain.AppUser;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import com.marianciuc.nexifly.users.subscription.SubscriptionService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keycloak replaced for integration tests: the token endpoint is a fake that issues {@link TestJwts} access tokens
 * whose claims are built from the users database exactly like the protocol mappers would (password {@code Demo1234!}
 * for every seeded user; refresh tokens rotate), and the admin API is a Mockito mock.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestKeycloak {

    public static final String PASSWORD = "Demo1234!";

    @Bean
    @Primary
    FakeKeycloakClient fakeKeycloakClient(UsersProperties props, JsonMapper json,
                                          ObjectProvider<AppUserRepository> users,
                                          ObjectProvider<CompanyRepository> companies,
                                          ObjectProvider<SubscriptionService> subscriptions) {
        return new FakeKeycloakClient(props, json, users, companies, subscriptions);
    }

    @Bean
    @Primary
    KeycloakAdminClient mockKeycloakAdminClient() {
        KeycloakAdminClient admin = mock(KeycloakAdminClient.class);
        when(admin.findUserIdByEmail(anyString())).thenReturn(Optional.of("kc-user"));
        when(admin.createUser(any())).thenReturn("kc-user");
        return admin;
    }

    public static class FakeKeycloakClient extends KeycloakClient {

        private record Grant(String email, String sid) {
        }

        private final ObjectProvider<AppUserRepository> users;
        private final ObjectProvider<CompanyRepository> companies;
        private final ObjectProvider<SubscriptionService> subscriptions;
        private final Map<String, Grant> refreshTokens = new ConcurrentHashMap<>();
        /** E-mails whose next token carries stale claims (Keycloak missed a sync). */
        public final Set<String> staleOnce = ConcurrentHashMap.newKeySet();
        public final List<String> loggedOut = new CopyOnWriteArrayList<>();

        FakeKeycloakClient(UsersProperties props, JsonMapper json, ObjectProvider<AppUserRepository> users,
                           ObjectProvider<CompanyRepository> companies,
                           ObjectProvider<SubscriptionService> subscriptions) {
            super(props, json);
            this.subscriptions = subscriptions;
            this.users = users;
            this.companies = companies;
        }

        @Override
        public KeycloakTokens passwordGrant(String username, String password) {
            AppUser user = users.getObject().findByEmailIgnoreCase(username).orElse(null);
            if (user == null || !PASSWORD.equals(password) || AppUser.INVITED.equals(user.getStatus())) {
                throw new DomainException("AUTH_INVALID_CREDENTIALS", HttpStatus.UNAUTHORIZED, "Invalid e-mail or password");
            }
            return issue(user.getEmail(), UUID.randomUUID().toString());
        }

        @Override
        public SsoIdentity exchangeCode(String code, String redirectUri, String codeVerifier, String nonce) {
            // Code "sso-<email>" or "sso-<email>;nonce=<n>": the ID token Keycloak would issue carries that nonce.
            String email = code.startsWith("sso-") ? code.substring(4) : null;
            if (email == null) {
                throw new DomainException("AUTH_CODE_INVALID", HttpStatus.UNAUTHORIZED, "Authorization code was rejected");
            }
            String idTokenNonce = null;
            int sep = email.indexOf(";nonce=");
            if (sep >= 0) {
                idTokenNonce = email.substring(sep + ";nonce=".length());
                email = email.substring(0, sep);
            }
            if (nonce != null && !nonce.isBlank() && !KeycloakClient.nonceMatches(nonce, idTokenNonce)) {
                throw new DomainException("AUTH_NONCE_MISMATCH", HttpStatus.UNAUTHORIZED,
                        "ID token nonce does not match the login request");
            }
            KeycloakTokens t = issue(email, UUID.randomUUID().toString());
            return new SsoIdentity(email, t.accessToken(), t.refreshToken(), t.expiresIn());
        }

        @Override
        public KeycloakTokens refresh(String keycloakRefreshToken) {
            Grant grant = keycloakRefreshToken == null ? null : refreshTokens.remove(keycloakRefreshToken);
            if (grant == null) {
                throw new DomainException("AUTH_REFRESH_INVALID", HttpStatus.UNAUTHORIZED, "Refresh token is invalid");
            }
            return issue(grant.email(), grant.sid());
        }

        @Override
        public void logout(String keycloakRefreshToken) {
            if (keycloakRefreshToken != null) {
                refreshTokens.remove(keycloakRefreshToken);
                loggedOut.add(keycloakRefreshToken);
            }
        }

        private KeycloakTokens issue(String email, String sid) {
            AppUser user = users.getObject().findByEmailIgnoreCase(email).orElseThrow();
            List<String> caps = user.getCompanyId() == null ? List.of()
                    : CompanyCapabilities.effective(companies.getObject().findById(user.getCompanyId()).orElse(null),
                            subscriptions.getObject().marketEnabled(user.getCompanyId()),
                            subscriptions.getObject().transportEnabled(user.getCompanyId()));
            if (staleOnce.remove(email)) {
                caps = List.of("STALE");
            }
            String access = TestJwts.builder().userId(user.getId()).companyId(user.getCompanyId())
                    .roles(user.getRoles()).capabilities(caps).email(user.getEmail()).claim("sid", sid)
                    .lifetime(Duration.ofMinutes(5)).build();
            String refresh = "kc-ref-" + UUID.randomUUID();
            refreshTokens.put(refresh, new Grant(email, sid));
            return new KeycloakTokens(access, refresh, 300);
        }
    }
}
