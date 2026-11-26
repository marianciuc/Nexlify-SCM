package com.marianciuc.nexifly.rfq.service;

import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.http.InternalRestClients;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import java.util.Optional;
import java.util.UUID;

/**
 * Buyer delivery locations from users ({@code GET /api/v1/companies/me/locations}, the same source orders uses).
 * "me" is the caller's tenant: {@link InternalRestClients} propagates and re-signs the buyer's identity, so the lookup
 * is only valid inside the buyer's own request. The default location is the one with {@code kind = DEFAULT}
 * (users {@code CompanyAddress}), else the first one. Best effort: empty when users is unreachable or has none.
 */
@Component
public class BuyerLocations {

    private static final Logger log = LoggerFactory.getLogger(BuyerLocations.class);

    private final RestClient users;

    public BuyerLocations(InternalRestClients clients,
                          @Value("${nexlify.rfq.users-url:${USERS_SERVICE_URL:http://localhost:8081}}") String usersUrl) {
        this.users = clients.forService(usersUrl);
    }

    public Optional<String> defaultLocationId(UUID buyerCompanyId) {
        if (!buyerCompanyId.equals(TenantContext.companyId().orElse(null))) {
            return Optional.empty();
        }
        try {
            JsonNode list = users.get().uri("/api/v1/companies/me/locations").retrieve().body(JsonNode.class);
            if (list == null) {
                return Optional.empty();
            }
            JsonNode items = list.has("content") ? list.path("content") : list;
            String first = null;
            for (JsonNode n : items) {
                String id = n.path("id").isValueNode() ? n.path("id").asString() : null;
                if (id == null || id.isBlank()) {
                    continue;
                }
                if (first == null) {
                    first = id;
                }
                if ("DEFAULT".equalsIgnoreCase(n.path("kind").asString(""))) {
                    return Optional.of(id);
                }
            }
            return Optional.ofNullable(first);
        } catch (RuntimeException e) {
            log.info("users default location lookup failed ({})", e.getMessage());
            return Optional.empty();
        }
    }
}
