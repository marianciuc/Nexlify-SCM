package com.marianciuc.nexifly.orders.order;

import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.orders.web.Roles;

/**
 * Service-to-service, for the TRANSPORT switch-off guard of users (WS-6): system identity only, the company is a path
 * key of the caller and never read from a user token (a user token answers 403). Not routed by the gateway.
 */
@RestController
public class SellerDeliveryUsageController {

    private final SellerDeliveryUsage usage;

    public SellerDeliveryUsageController(SellerDeliveryUsage usage) {
        this.usage = usage;
    }

    @GetMapping("/api/v1/internal/orders/companies/{companyId}/seller-deliveries")
    @PreAuthorize(Roles.SYSTEM_INTERNAL)
    public SellerDeliveryUsage.Usage sellerDeliveries(@PathVariable UUID companyId) {
        return usage.of(companyId);
    }
}
