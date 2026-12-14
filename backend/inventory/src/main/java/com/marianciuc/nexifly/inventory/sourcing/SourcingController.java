package com.marianciuc.nexifly.inventory.sourcing;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.inventory.common.Roles;

/**
 * Sourcing options for checkout (vault 39 §2.1/§5 {@code POST /api/v1/catalog/pricing/quote}, caller: orders with the
 * buyer's JWT or the internal client). A query done via POST: read-only. Line prices stay on
 * {@code GET /catalog/offers?ids=} (inventory-commands.md "Synchronous pricing call").
 */
@RestController
@RequestMapping("/api/v1/catalog/pricing")
public class SourcingController {

    private final SourcingService service;

    public SourcingController(SourcingService service) {
        this.service = service;
    }

    @PostMapping("/quote")
    @PreAuthorize(Roles.CATALOG_READ)
    public SourcingService.QuoteResponse quote(@RequestBody SourcingService.QuoteRequest req) {
        return service.quote(req);
    }
}
