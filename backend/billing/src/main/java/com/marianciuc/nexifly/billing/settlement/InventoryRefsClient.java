package com.marianciuc.nexifly.billing.settlement;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.http.InternalRestClients;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Synchronous reads of inventory's counterparties and purchase orders for settlements, always with the system identity
 * (the company travels in the path). "No such row" is only a 404 whose problem body carries the row's own code; a
 * missing route or a proxy page is a 404 as well and must not read as "unknown counterparty", so every other failure
 * (HTTP error, garbage, timeout, I/O) is 503 {@code DEPENDENCY_UNAVAILABLE}. Callers turn the empty result into their
 * own 422. Binds {@code billing.inventory.base-url} itself: {@code settlement} may not import {@code direct}.
 */
@Slf4j
@Component
public class InventoryRefsClient {

    static final String COUNTERPARTY_NOT_FOUND = "COUNTERPARTY_NOT_FOUND";
    static final String PURCHASE_ORDER_NOT_FOUND = "PURCHASE_ORDER_NOT_FOUND";

    /** A counterparty as inventory keeps it (archived ones too). */
    public record CounterpartyData(UUID id, String name, String shortName, String nip, String street,
                                   String postalCode, String city, String country, boolean isCustomer,
                                   boolean isSupplier, String status, Integer paymentTermDays) {
    }

    /** A purchase order as far as billing needs it. */
    public record PurchaseOrderData(UUID id, String number, UUID counterpartyId, String status,
                                    BigDecimal totalGross) {
    }

    private final RestClient rest;
    private final JsonMapper json = JsonMapper.builder().build();

    public InventoryRefsClient(InternalRestClients clients,
                               @Value("${billing.inventory.base-url:http://localhost:8083}") String baseUrl) {
        this.rest = clients.forServiceAsSystem(baseUrl);
    }

    /** Empty when the company has no such counterparty. */
    public Optional<CounterpartyData> counterparty(UUID companyId, UUID counterpartyId) {
        return get("/api/v1/internal/inventory/counterparties/{companyId}/{counterpartyId}", COUNTERPARTY_NOT_FOUND,
                CounterpartyData.class, companyId, counterpartyId);
    }

    /** Empty when the company has no such purchase order. */
    public Optional<PurchaseOrderData> purchaseOrder(UUID companyId, UUID orderId) {
        return get("/api/v1/internal/inventory/purchase-orders/{companyId}/{orderId}/ref", PURCHASE_ORDER_NOT_FOUND,
                PurchaseOrderData.class, companyId, orderId);
    }

    private <T> Optional<T> get(String uri, String notFoundCode, Class<T> type, UUID companyId, UUID id) {
        try {
            String body = rest.get().uri(uri, companyId, id).retrieve().body(String.class);
            if (body == null || body.isBlank()) {
                throw unavailable("empty answer", null);
            }
            return Optional.of(json.readValue(body, type));
        } catch (HttpClientErrorException.NotFound e) {
            if (notFoundCode.equals(problemCode(e.getResponseBodyAsString()))) {
                return Optional.empty();
            }
            throw unavailable("HTTP 404 without " + notFoundCode + " (route missing?)", e);
        } catch (RestClientException | JacksonException e) {
            // status and exception type only: a response body may carry tenant data
            String why = e instanceof RestClientResponseException r ? "HTTP " + r.getStatusCode().value()
                    : e.getClass().getSimpleName();
            throw unavailable(why, e);
        }
    }

    /** {@code code} of a ProblemDetail body; null when the body is not one. */
    private String problemCode(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            JsonNode code = json.readTree(body).path("code");
            return code.isMissingNode() || code.isNull() ? null : code.asString();
        } catch (JacksonException e) {
            return null;
        }
    }

    private static DomainException unavailable(String why, Exception cause) {
        log.warn("inventory reference unavailable: {}", why);
        DomainException e = new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                "inventory is unavailable");
        if (cause != null) {
            e.initCause(cause);
        }
        return e;
    }
}
