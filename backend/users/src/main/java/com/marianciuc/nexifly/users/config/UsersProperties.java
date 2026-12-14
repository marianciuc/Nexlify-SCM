package com.marianciuc.nexifly.users.config;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Service configuration ({@code nexlify.users.*}). Secrets (Keycloak client secret) come from the environment only.
 *
 * @param accessTtl        opaque access token lifetime (Redis TTL), capped by the Keycloak JWT {@code exp} (note 31: 5 min)
 * @param refreshTtl       opaque refresh token lifetime (note 31: 30 min = Keycloak SSO idle timeout)
 * @param inviteTtl        set-password link lifetime
 * @param kybSla           SLA of a KYB case
 * @param frontendBaseUrl  used in invitation links
 * @param keycloak         Keycloak client: code exchange, password grant, refresh, admin API (service account)
 * @param defaultScopes    legacy {@code securityScopes} returned to the UI
 * @param inventoryUrl     inventory service base URL (plan usage: warehouse count for the downgrade guard)
 * @param logisticUrl      logistic service base URL (transport usage: TRANSPORT switch-off guard, vehicle count)
 * @param ordersUrl        orders service base URL (accepted seller-carried orders: TRANSPORT switch-off guard)
 */
@ConfigurationProperties("nexlify.users")
public record UsersProperties(
        @DefaultValue("5m") Duration accessTtl,
        @DefaultValue("30m") Duration refreshTtl,
        @DefaultValue("72h") Duration inviteTtl,
        @DefaultValue("24h") Duration kybSla,
        @DefaultValue("http://localhost:3000") String frontendBaseUrl,
        @DefaultValue Keycloak keycloak,
        @DefaultValue({"MOD_001_001", "MOD_001_002"}) List<String> defaultScopes,
        @DefaultValue("http://localhost:8083") String inventoryUrl,
        @DefaultValue("http://localhost:8084") String logisticUrl,
        @DefaultValue("http://localhost:8082") String ordersUrl) {

    /**
     * @param url          Keycloak base URL
     * @param realm        realm name
     * @param clientId     confidential client used for the token grants; its service account syncs users
     * @param clientSecret from env {@code KEYCLOAK_CLIENT_SECRET}; blank disables login (→ 503 SSO_NOT_CONFIGURED)
     */
    public record Keycloak(
            @DefaultValue("http://localhost:9090") String url,
            @DefaultValue("nexlify") String realm,
            @DefaultValue("application-client") String clientId,
            @DefaultValue("") String clientSecret) {
    }
}
