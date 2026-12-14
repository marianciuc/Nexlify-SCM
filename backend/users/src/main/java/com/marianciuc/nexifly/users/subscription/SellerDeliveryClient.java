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
 * Seller-carried orders held by orders: {@code GET /api/v1/internal/orders/companies/{companyId}/seller-deliveries} →
 * {@code {openSellerDeliveries}}. System identity. Used by the TRANSPORT switch-off guard: an accepted order billed as
 * carried by the seller has no shipment in logistic until it is paid. Orders down (or an empty answer) → 503
 * DEPENDENCY_UNAVAILABLE, never silently "none".
 */
@Component
public class SellerDeliveryClient {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SellerDeliveryClient.class);

    private final RestClient http;

    @Autowired
    public SellerDeliveryClient(InternalRestClients clients, UsersProperties props) {
        this(clients.forServiceAsSystem(props.ordersUrl()));
    }

    SellerDeliveryClient(RestClient http) {
        this.http = http;
    }

    record Usage(Long openSellerDeliveries) {
    }

    /** Orders of the company with {@code deliveryMode = SELLER} from checkout until delivered. */
    public long openSellerDeliveries(UUID companyId) {
        Usage usage;
        try {
            usage = http.get().uri("/api/v1/internal/orders/companies/{companyId}/seller-deliveries", companyId)
                    .retrieve().body(Usage.class);
        } catch (RestClientException e) {
            log.warn("orders seller-deliveries call failed for company {}", companyId, e);
            throw new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                    "orders is unavailable");
        }
        if (usage == null || usage.openSellerDeliveries() == null) {
            throw new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                    "orders returned an empty seller-deliveries answer");
        }
        return usage.openSellerDeliveries();
    }
}
