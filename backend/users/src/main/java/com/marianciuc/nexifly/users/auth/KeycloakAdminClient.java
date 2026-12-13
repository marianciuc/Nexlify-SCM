package com.marianciuc.nexifly.users.auth;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import com.marianciuc.nexifly.users.config.UsersProperties;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

/**
 * Keycloak admin REST API through the service account of {@code application-client} (realm-management roles
 * {@code manage-users}, {@code view-users}, {@code query-users}, {@code view-realm}). Only the users service holds
 * that client's secret. Failures surface as {@code RestClientException}; callers decide on retries.
 */
@Component
public class KeycloakAdminClient {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(KeycloakAdminClient.class);

    /** Realm roles owned by Nexlify (upper-case, note 27 §6); Keycloak's own roles are left untouched. */
    private static final Pattern NEXLIFY_ROLE = Pattern.compile("[A-Z][A-Z0-9_]*");
    private static final ParameterizedTypeReference<List<Map<String, Object>>> LIST =
            new ParameterizedTypeReference<>() {
            };

    private final UsersProperties.Keycloak cfg;
    private final Clock clock;
    private final RestClient http;
    private String token;
    private Instant renewAt = Instant.MIN;

    public KeycloakAdminClient(UsersProperties props, Clock clock) {
        this.cfg = props.keycloak();
        this.clock = clock;
        this.http = RestClient.create();
    }

    /** Keycloak id of the user whose username (= e-mail in Nexlify) or e-mail is {@code email}. */
    public Optional<String> findUserIdByEmail(String email) {
        Optional<String> byUsername = find("username", email);
        return byUsername.isPresent() ? byUsername : find("email", email);
    }

    private Optional<String> find(String field, String value) {
        List<Map<String, Object>> found = http.get()
                .uri(admin("/users?" + field + "={value}&exact=true&briefRepresentation=true"), value)
                .headers(h -> h.setBearerAuth(token()))
                .retrieve()
                .body(LIST);
        return found == null ? Optional.empty() : found.stream()
                .filter(u -> value.equalsIgnoreCase(String.valueOf(u.get(field))))
                .map(u -> String.valueOf(u.get("id")))
                .findFirst();
    }

    /** @return Keycloak id of the created user */
    public String createUser(Map<String, Object> representation) {
        URI location = http.post().uri(admin("/users"))
                .headers(h -> h.setBearerAuth(token()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(representation)
                .retrieve()
                .toBodilessEntity()
                .getHeaders().getLocation();
        if (location == null) {
            throw new IllegalStateException("Keycloak created a user without a Location header");
        }
        String path = location.getPath();
        return path.substring(path.lastIndexOf('/') + 1);
    }

    public void updateUser(String id, Map<String, Object> representation) {
        http.put().uri(admin("/users/{id}"), id)
                .headers(h -> h.setBearerAuth(token()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(representation)
                .retrieve()
                .toBodilessEntity();
    }

    /** Makes the user's Nexlify realm roles exactly {@code desired}. */
    public void setRealmRoles(String id, Set<String> desired) {
        List<Map<String, Object>> current = http.get().uri(admin("/users/{id}/role-mappings/realm"), id)
                .headers(h -> h.setBearerAuth(token()))
                .retrieve()
                .body(LIST);
        List<Map<String, Object>> remove = new ArrayList<>();
        List<String> present = new ArrayList<>();
        for (Map<String, Object> role : current == null ? List.<Map<String, Object>>of() : current) {
            String name = String.valueOf(role.get("name"));
            if (!NEXLIFY_ROLE.matcher(name).matches()) {
                continue;
            }
            if (desired.contains(name)) {
                present.add(name);
            } else {
                remove.add(role);
            }
        }
        List<Map<String, Object>> add = new ArrayList<>();
        for (String name : desired) {
            if (!present.contains(name)) {
                try {
                    add.add(http.get().uri(admin("/roles/{name}"), name)
                            .headers(h -> h.setBearerAuth(token()))
                            .retrieve()
                            .body(new ParameterizedTypeReference<Map<String, Object>>() {
                            }));
                } catch (org.springframework.web.client.HttpClientErrorException.NotFound e) {
                    // the service account has no manage-realm, so it cannot create the role: say what to do
                    log.error("Keycloak realm role {} does not exist: a realm imported before it was added needs it "
                            + "created once (backend/README.md, 'Realm roles of an existing realm')", name);
                    throw new IllegalStateException("Keycloak realm role " + name + " is missing in the realm");
                }
            }
        }
        if (!remove.isEmpty()) {
            http.method(org.springframework.http.HttpMethod.DELETE).uri(admin("/users/{id}/role-mappings/realm"), id)
                    .headers(h -> h.setBearerAuth(token()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(remove)
                    .retrieve()
                    .toBodilessEntity();
        }
        if (!add.isEmpty()) {
            http.post().uri(admin("/users/{id}/role-mappings/realm"), id)
                    .headers(h -> h.setBearerAuth(token()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(add)
                    .retrieve()
                    .toBodilessEntity();
        }
    }

    public void resetPassword(String id, String password) {
        http.put().uri(admin("/users/{id}/reset-password"), id)
                .headers(h -> h.setBearerAuth(token()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("type", "password", "value", password, "temporary", false))
                .retrieve()
                .toBodilessEntity();
    }

    /** One page of realm users with attributes (orphan cleanup); service-account users are included by Keycloak. */
    public List<Map<String, Object>> listUsers(int first, int max) {
        List<Map<String, Object>> page = http.get()
                .uri(admin("/users?first={first}&max={max}&briefRepresentation=false"), first, max)
                .headers(h -> h.setBearerAuth(token()))
                .retrieve()
                .body(LIST);
        return page == null ? List.of() : page;
    }

    public void deleteUser(String id) {
        http.delete().uri(admin("/users/{id}"), id)
                .headers(h -> h.setBearerAuth(token()))
                .retrieve()
                .toBodilessEntity();
    }

    /** The admin API is usable (service-account secret configured). */
    public boolean configured() {
        return cfg.clientSecret() != null && !cfg.clientSecret().isBlank();
    }

    private String admin(String path) {
        return cfg.url() + "/admin/realms/" + cfg.realm() + path;
    }

    /** Service-account token, cached until 30 s before expiry. */
    @SuppressWarnings("unchecked")
    private synchronized String token() {
        if (token != null && clock.instant().isBefore(renewAt)) {
            return token;
        }
        if (cfg.clientSecret() == null || cfg.clientSecret().isBlank()) {
            throw new IllegalStateException("Keycloak sync needs KEYCLOAK_CLIENT_SECRET (service account of "
                    + cfg.clientId() + ")");
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", cfg.clientId());
        form.add("client_secret", cfg.clientSecret());
        Map<String, Object> body = http.post()
                .uri(cfg.url() + "/realms/" + cfg.realm() + "/protocol/openid-connect/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(Map.class);
        if (body == null || !(body.get("access_token") instanceof String value)) {
            throw new IllegalStateException("Keycloak returned no service-account token");
        }
        long expiresIn = body.get("expires_in") instanceof Number n ? n.longValue() : 60L;
        token = value;
        renewAt = clock.instant().plusSeconds(Math.max(5, expiresIn - 30));
        return token;
    }
}
