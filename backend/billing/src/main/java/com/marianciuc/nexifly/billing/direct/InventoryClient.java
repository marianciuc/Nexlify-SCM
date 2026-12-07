package com.marianciuc.nexifly.billing.direct;

import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.http.InternalRestClients;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Synchronous call to inventory for the invoice snapshot of a sales order, always with the system identity (the
 * caller's company travels in the path). Unlike {@code UsersClient} nothing degrades silently: an invoice must never
 * be issued from a guess, so every failure but "no such order" is 503 {@code DEPENDENCY_UNAVAILABLE}. "No such order"
 * is only a 404 whose problem body carries {@code code = SALES_ORDER_NOT_FOUND}; any other 404 (a missing route, a
 * proxy page) means inventory is not answering as expected.
 */
@Slf4j
@Component
public class InventoryClient {

    static final String SALES_ORDER_NOT_FOUND = "SALES_ORDER_NOT_FOUND";

    private final RestClient rest;
    private final JsonMapper json;

    public InventoryClient(InventoryProperties props, JsonMapper json, InternalRestClients clients) {
        this.rest = clients.forServiceAsSystem(props.baseUrl());
        this.json = json;
    }

    public InvoiceSource fetch(UUID companyId, UUID orderId) {
        try {
            String body = rest.get()
                    .uri("/api/v1/internal/inventory/sales-orders/{companyId}/{orderId}/invoice-source", companyId, orderId)
                    .retrieve()
                    .body(String.class);
            if (body == null || body.isBlank()) {
                throw unavailable("empty answer", null);
            }
            return json.readValue(body, InvoiceSource.class);
        } catch (HttpClientErrorException.NotFound e) {
            if (SALES_ORDER_NOT_FOUND.equals(problemCode(e.getResponseBodyAsString()))) {
                throw new NotFoundException(SALES_ORDER_NOT_FOUND, "Sales order not found");
            }
            throw unavailable("404 without " + SALES_ORDER_NOT_FOUND + " (route missing?)", e);
        } catch (RestClientException | JacksonException e) {
            throw unavailable(e.getMessage(), e);
        }
    }

    /** {@code code} of a ProblemDetail body; null when the body is not one (e.g. the 404 page of a missing route). */
    private String problemCode(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            tools.jackson.databind.JsonNode code = json.readTree(body).path("code");
            return code.isMissingNode() || code.isNull() ? null : code.asString();
        } catch (JacksonException e) {
            return null;
        }
    }

    private static DomainException unavailable(String why, Exception cause) {
        log.warn("inventory invoice-source unavailable: {}", why);
        DomainException e = new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                "inventory is unavailable");
        if (cause != null) {
            e.initCause(cause);
        }
        return e;
    }
}
