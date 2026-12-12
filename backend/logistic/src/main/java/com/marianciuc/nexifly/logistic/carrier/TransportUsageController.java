package com.marianciuc.nexifly.logistic.carrier;

import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * Service-to-service: what a company's fleet still does, for {@code users} (TRANSPORT switch-off guard and the
 * subscription's price line). System identity only; the company id is a path key of the caller (users), never read
 * from a user token, so a user token answers 403.
 */
@RestController
public class TransportUsageController {

    private final TransportUsageQuery query;

    public TransportUsageController(TransportUsageQuery query) {
        this.query = query;
    }

    @GetMapping("/api/v1/internal/logistics/companies/{companyId}/transport-usage")
    @PreAuthorize("hasRole('SYSTEM_INTERNAL')")
    public TransportUsageQuery.TransportUsage usage(@PathVariable UUID companyId) {
        return query.usage(companyId);
    }
}
