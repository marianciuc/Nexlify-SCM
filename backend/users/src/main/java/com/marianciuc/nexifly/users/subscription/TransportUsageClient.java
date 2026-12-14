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
 * Transport usage held by logistic: {@code GET /api/v1/internal/logistics/companies/{companyId}/transport-usage} →
 * {@code {activeVehicles, openTrips, openShipments}}. System identity. Used by the TRANSPORT switch-off guard and the
 * subscription view; logistic down (or an empty answer) → 503 DEPENDENCY_UNAVAILABLE, never silently "no usage".
 */
@Component
public class TransportUsageClient {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TransportUsageClient.class);

    private final RestClient http;

    @Autowired
    public TransportUsageClient(InternalRestClients clients, UsersProperties props) {
        this(clients.forServiceAsSystem(props.logisticUrl()));
    }

    TransportUsageClient(RestClient http) {
        this.http = http;
    }

    /** @param openTrips APPROVED or IN_PROGRESS trips; @param openShipments planned, not delivered or cancelled */
    public record TransportUsage(long activeVehicles, long openTrips, long openShipments) {
    }

    public TransportUsage usage(UUID companyId) {
        try {
            TransportUsage usage = http.get()
                    .uri("/api/v1/internal/logistics/companies/{companyId}/transport-usage", companyId)
                    .retrieve().body(TransportUsage.class);
            if (usage == null) {
                throw new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                        "logistic returned an empty transport usage");
            }
            return usage;
        } catch (RestClientException e) {
            log.warn("logistic transport-usage call failed for company {}", companyId, e);
            throw new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                    "logistic is unavailable");
        }
    }
}
