package com.marianciuc.nexifly.orders.sourcing;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.orders.web.Roles;

/**
 * Offer comparison facade for inventory {@code best-offers} (vault 39 §5). Called by inventory with the buyer's JWT
 * (PURCHASER); a query done via POST, read-only.
 */
@RestController
@RequestMapping("/api/v1/orders/cart")
public class OfferComparisonController {

    private final OfferComparisonService service;

    public OfferComparisonController(OfferComparisonService service) {
        this.service = service;
    }

    @PostMapping("/offer-comparison")
    @PreAuthorize(Roles.BUYER)
    public OfferComparisonService.Response compare(@RequestBody OfferComparisonService.Request body) {
        return service.compare(TenantContext.requireCompanyId(), body);
    }
}
