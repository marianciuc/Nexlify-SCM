package com.marianciuc.nexifly.inventory.trade.purchase;

import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.inventory.common.Roles;

/** Called by billing (system identity, hence the company in the path) before it books a supplier invoice. */
@RestController
public class PurchaseOrderRefController {

    private final PurchaseOrderService service;

    public PurchaseOrderRefController(PurchaseOrderService service) {
        this.service = service;
    }

    /** Another company's order is 404 {@code PURCHASE_ORDER_NOT_FOUND}. */
    @GetMapping("/api/v1/internal/inventory/purchase-orders/{companyId}/{orderId}/ref")
    @PreAuthorize(Roles.SYSTEM_INTERNAL)
    public PurchaseOrderRefView ref(@PathVariable UUID companyId, @PathVariable UUID orderId) {
        return PurchaseOrderRefView.of(service.requireOwn(companyId, orderId));
    }
}
