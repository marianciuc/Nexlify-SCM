package com.marianciuc.nexifly.users.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Map;
import java.util.function.Supplier;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.users.config.UsersProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Back channel to the Keycloak token endpoint (client {@code application-client}, confidential): SSO code exchange
 * with PKCE (SCR-004, ADR-022), password grant (direct access grants, only when password login is enabled),
 * refresh-token grant (rotation) and RP logout. The tokens come straight from Keycloak over the back channel; the
 * access JWT is nevertheless verified with the service's {@code JwtDecoder} before it is stored (AuthService).
 */
@Component
public class KeycloakClient {

    private static final Logger log = LoggerFactory.getLogger(KeycloakClient.class);

    /** Keycloak token response: access JWT (5 min), refresh token (30 min, rotated), access lifetime in seconds. */
    public record KeycloakTokens(String accessToken, String refreshToken, long expiresIn) {
    }

    /** Result of the SSO code exchange: e-mail from the ID token plus the Keycloak tokens. */
    public record SsoIdentity(String email, String accessToken, String refreshToken, long expiresIn) {

        public KeycloakTokens tokens() {
            return new KeycloakTokens(accessToken, refreshToken, expiresIn);
        }
    }

    private final UsersProperties.Keycloak cfg;
    private final RestClient http;
    private final JsonMapper json;

    public KeycloakClient(UsersProperties props, JsonMapper json) {
        this.cfg = props.keycloak();
        this.http = RestClient.create();
        this.json = json;
    }

    /**
     * Code exchange. {@code nonce} is the value the SPA put into the authorization request (OIDC Core 3.1.2.1);
     * the SPA never sees the ID token (BFF exchange, ADR-022), so the {@code nonce} claim is compared here
     * (OIDC Core 3.1.3.7 p. 11). A supplied nonce without an ID token, or with a different claim, is a code-injection
     * / replay attempt: the Keycloak session that the exchange just opened is ended and the call fails with 401
     * {@code AUTH_NONCE_MISMATCH}. The ID token comes straight from Keycloak over the back channel, so its signature
     * check may be skipped (OIDC Core 3.1.3.7 p. 6); the access JWT is verified by AuthService anyway.
     */
    public SsoIdentity exchangeCode(String code, String redirectUri, String codeVerifier, String nonce) {
        MultiValueMap<String, String> form = form("authorization_code");
        form.add("code", code);
        form.add("redirect_uri", redirectUri);
        if (codeVerifier != null && !codeVerifier.isBlank()) {
            form.add("code_verifier", codeVerifier);
        }
        Map<String, Object> body = token(form, () -> new DomainException("AUTH_CODE_INVALID", HttpStatus.UNAUTHORIZED,
                "Authorization code was rejected"));
        String idToken = (String) body.get("id_token");
        String access = (String) body.get("access_token");
        if (nonce != null && !nonce.isBlank() && !nonceMatches(nonce, claim(idToken, "nonce"))) {
            log.warn("SSO code exchange rejected: ID token nonce does not match the authorization request");
            logout((String) body.get("refresh_token"));
            throw new DomainException("AUTH_NONCE_MISMATCH", HttpStatus.UNAUTHORIZED,
                    "ID token nonce does not match the login request");
        }
        String email = claim(idToken != null ? idToken : access, "email");
        if (email == null) {
            throw new DomainException("AUTH_CODE_INVALID", HttpStatus.UNAUTHORIZED, "Token carries no e-mail");
        }
        return new SsoIdentity(email, access, (String) body.get("refresh_token"), expiresIn(body));
    }

    /** Constant-time comparison; a missing claim never matches. */
    public static boolean nonceMatches(String expected, String actual) {
        if (actual == null) {
            return false;
        }
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), actual.getBytes(StandardCharsets.UTF_8));
    }

    /** Resource-owner password grant (ADR-022: only with {@code nexlify.auth.password-login.enabled=true}). */
    public KeycloakTokens passwordGrant(String username, String password) {
        MultiValueMap<String, String> form = form("password");
        form.add("username", username);
        form.add("password", password);
        return tokens(token(form, () -> new DomainException("AUTH_INVALID_CREDENTIALS", HttpStatus.UNAUTHORIZED,
                "Invalid e-mail or password")));
    }

    /** Refresh-token grant; Keycloak rotates the refresh token (realm {@code revokeRefreshToken=true}). */
    public KeycloakTokens refresh(String keycloakRefreshToken) {
        MultiValueMap<String, String> form = form("refresh_token");
        form.add("refresh_token", keycloakRefreshToken);
        return tokens(token(form, () -> new DomainException("AUTH_REFRESH_INVALID", HttpStatus.UNAUTHORIZED,
                "Refresh token is invalid or expired")));
    }

    /** Best-effort RP logout of the Keycloak session; failures are logged, never surfaced to the caller. */
    public void logout(String keycloakRefreshToken) {
        if (keycloakRefreshToken == null || keycloakRefreshToken.isBlank() || !configured()) {
            return;
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", cfg.clientId());
        form.add("client_secret", cfg.clientSecret());
        form.add("refresh_token", keycloakRefreshToken);
        try {
            http.post()
                    .uri(cfg.url() + "/realms/" + cfg.realm() + "/protocol/openid-connect/logout")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException e) {
            log.warn("Keycloak logout failed: {}", e.getMessage());
        }
    }

    private boolean configured() {
        return cfg.clientSecret() != null && !cfg.clientSecret().isBlank();
    }

    private MultiValueMap<String, String> form(String grantType) {
        if (!configured()) {
            throw new DomainException("SSO_NOT_CONFIGURED", HttpStatus.SERVICE_UNAVAILABLE,
                    "Keycloak client secret is not configured (KEYCLOAK_CLIENT_SECRET)");
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", grantType);
        form.add("client_id", cfg.clientId());
        form.add("client_secret", cfg.clientSecret());
        return form;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> token(MultiValueMap<String, String> form, Supplier<DomainException> rejected) {
        Map<String, Object> body;
        try {
            body = http.post()
                    .uri(cfg.url() + "/realms/" + cfg.realm() + "/protocol/openid-connect/token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(Map.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().is4xxClientError()) {
                log.info("Keycloak rejected grant {}: {} {}", form.getFirst("grant_type"), e.getStatusCode().value(),
                        e.getResponseBodyAsString());
                throw rejected.get();
            }
            throw unavailable(e);
        } catch (RestClientException e) {
            throw unavailable(e);
        }
        if (body == null || !(body.get("access_token") instanceof String)) {
            throw rejected.get();
        }
        return body;
    }

    private static DomainException unavailable(RestClientException e) {
        log.warn("Keycloak token endpoint unavailable: {}", e.getMessage());
        return new DomainException("SSO_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "Keycloak is unavailable");
    }

    private static KeycloakTokens tokens(Map<String, Object> body) {
        return new KeycloakTokens((String) body.get("access_token"), (String) body.get("refresh_token"), expiresIn(body));
    }

    private static long expiresIn(Map<String, Object> body) {
        return body.get("expires_in") instanceof Number n ? n.longValue() : 300L;
    }

    String claim(String jwt, String name) {
        if (jwt == null) {
            return null;
        }
        String[] parts = jwt.split("\\.");
        if (parts.length < 2) {
            return null;
        }
        JsonNode node = json.readTree(new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8));
        JsonNode v = node.get(name);
        return v == null || v.isNull() ? null : v.asString();
    }
}
