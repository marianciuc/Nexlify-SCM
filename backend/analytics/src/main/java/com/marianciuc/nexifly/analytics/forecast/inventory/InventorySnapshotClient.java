package com.marianciuc.nexifly.analytics.forecast.inventory;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.http.InternalRestClients;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads inventory's replenishment snapshot with the system identity; the company travels in the path and always comes
 * from the caller's context. Must never be called inside a database transaction. Any HTTP error, timeout or I/O
 * problem is 503 {@code DEPENDENCY_UNAVAILABLE}: a forecast is never built from a guess.
 */
@Slf4j
@Component
public class InventorySnapshotClient {

    private final RestClient rest;
    private final JsonMapper json;

    @Autowired
    public InventorySnapshotClient(InternalRestClients clients,
                                   @Value("${nexlify.analytics.inventory.base-url:http://localhost:8083}") String baseUrl,
                                   @Value("${nexlify.analytics.inventory.timeout:PT10S}") Duration timeout,
                                   JsonMapper json) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(timeout).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(timeout);
        // mutate() keeps the base URL and the system-identity interceptor of forServiceAsSystem
        this.rest = clients.forServiceAsSystem(baseUrl).mutate().requestFactory(factory).build();
        this.json = json;
    }

    /** For tests: a ready client. */
    InventorySnapshotClient(RestClient rest, JsonMapper json) {
        this.rest = rest;
        this.json = json;
    }

    public InventorySnapshot snapshot(UUID companyId) {
        return read(rest.get()
                .uri("/api/v1/internal/inventory/companies/{companyId}/replenishment-snapshot", companyId));
    }

    /** Only the blocks of one product (no row at all when it is archived with no stock or not the company's). */
    public InventorySnapshot snapshot(UUID companyId, UUID productId) {
        return read(rest.get().uri(
                "/api/v1/internal/inventory/companies/{companyId}/replenishment-snapshot?productId={productId}",
                companyId, productId));
    }

    private InventorySnapshot read(RestClient.RequestHeadersSpec<?> request) {
        try {
            String body = request
                    .retrieve()
                    .body(String.class);
            if (body == null || body.isBlank()) {
                throw unavailable("empty answer", null);
            }
            InventorySnapshot snapshot = json.readValue(body, InventorySnapshot.class);
            if (snapshot == null || snapshot.products() == null) {
                throw unavailable("malformed answer", null);
            }
            return snapshot;
        } catch (RestClientException | JacksonException e) {
            throw unavailable(e.getMessage(), e);
        }
    }

    private static DomainException unavailable(String why, Exception cause) {
        log.warn("inventory replenishment snapshot unavailable: {}", why);
        DomainException e = new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                "inventory is unavailable");
        if (cause != null) {
            e.initCause(cause);
        }
        return e;
    }
}
