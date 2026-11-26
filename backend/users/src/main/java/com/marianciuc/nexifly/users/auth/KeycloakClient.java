package com.marianciuc.nexifly.users.auth;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.users.config.UsersProperties;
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
 * Keycloak SSO (SCR-004): exchanges the authorization code for tokens and reads the e-mail from the ID token.
 * The token comes straight from Keycloak over the back channel, so the signature is not re-verified here
 * (OIDC Core §3.1.3.7 allows skipping it for tokens received directly from the token endpoint over TLS).
 */
@Component
public class KeycloakClient {

    public record SsoIdentity(String email, String accessToken, String refreshToken) {
    }

    private final UsersProperties.Keycloak cfg;
    private final RestClient http;
    private final JsonMapper json;

    public KeycloakClient(UsersProperties props, JsonMapper json) {
        this.cfg = props.keycloak();
        this.http = RestClient.create();
        this.json = json;
    }

    @SuppressWarnings("unchecked")
    public SsoIdentity exchangeCode(String code, String redirectUri, String codeVerifier) {
        if (cfg.clientSecret() == null || cfg.clientSecret().isBlank()) {
            throw new DomainException("SSO_NOT_CONFIGURED", HttpStatus.SERVICE_UNAVAILABLE,
                    "Keycloak client secret is not configured (KEYCLOAK_CLIENT_SECRET)");
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", cfg.clientId());
        form.add("client_secret", cfg.clientSecret());
        form.add("code", code);
        form.add("redirect_uri", redirectUri);
        if (codeVerifier != null && !codeVerifier.isBlank()) {
            form.add("code_verifier", codeVerifier);
        }
        Map<String, Object> body;
        try {
            body = http.post()
                    .uri(cfg.url() + "/realms/" + cfg.realm() + "/protocol/openid-connect/token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(Map.class);
        } catch (RestClientResponseException e) {
            throw new DomainException("AUTH_CODE_INVALID", HttpStatus.UNAUTHORIZED, "Authorization code was rejected");
        } catch (RestClientException e) {
            throw new DomainException("SSO_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "Keycloak is unavailable");
        }
        if (body == null) {
            throw new DomainException("AUTH_CODE_INVALID", HttpStatus.UNAUTHORIZED, "Empty token response");
        }
        String idToken = (String) body.get("id_token");
        String access = (String) body.get("access_token");
        String email = claim(idToken != null ? idToken : access, "email");
        if (email == null) {
            throw new DomainException("AUTH_CODE_INVALID", HttpStatus.UNAUTHORIZED, "Token carries no e-mail");
        }
        return new SsoIdentity(email, access, (String) body.get("refresh_token"));
    }

    /** Best-effort RP logout of the Keycloak SSO session; failures are logged, never surfaced to the caller. */
    public void logout(String keycloakRefreshToken) {
        if (keycloakRefreshToken == null || keycloakRefreshToken.isBlank()
                || cfg.clientSecret() == null || cfg.clientSecret().isBlank()) {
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
            LoggerFactory.getLogger(KeycloakClient.class).warn("Keycloak logout failed: {}", e.getMessage());
        }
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
