package com.marianciuc.nexifly.users.subscription;

import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.http.InternalRestClients;
import com.marianciuc.nexifly.users.config.UsersProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Plan usage held by inventory: {@code GET /api/v1/internal/inventory/plan-usage/{companyId}} → {@code {warehouses}}.
 * System identity ({@code forServiceAsSystem}). Used by the downgrade guard; inventory down → 503.
 */
@Component
public class InventoryUsageClient {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(InventoryUsageClient.class);

    private final RestClient http;

    @Autowired
    public InventoryUsageClient(InternalRestClients clients, UsersProperties props) {
        this(clients.forServiceAsSystem(props.inventoryUrl()));
    }

    InventoryUsageClient(RestClient http) {
        this.http = http;
    }

    private record PlanUsage(int warehouses) {
    }

    /** Number of warehouses of the company. */
    public int warehouses(UUID companyId) {
        try {
            PlanUsage usage = http.get().uri("/api/v1/internal/inventory/plan-usage/{companyId}", companyId)
                    .retrieve().body(PlanUsage.class);
            if (usage == null) {
                throw new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                        "inventory returned an empty plan usage");
            }
            return usage.warehouses();
        } catch (RestClientException e) {
            log.warn("inventory plan-usage call failed for company {}", companyId, e);
            throw new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                    "inventory is unavailable");
        }
    }
}
