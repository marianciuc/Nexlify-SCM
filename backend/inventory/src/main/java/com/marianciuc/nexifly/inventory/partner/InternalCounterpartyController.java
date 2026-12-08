package com.marianciuc.nexifly.inventory.partner;

import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.inventory.common.Roles;

/** Called by billing (system identity, hence the company in the path) to name a counterparty of a payment. */
@RestController
public class InternalCounterpartyController {

    private final CounterpartyService service;

    public InternalCounterpartyController(CounterpartyService service) {
        this.service = service;
    }

    /** Archived counterparties are served too; another company's id is 404 {@code COUNTERPARTY_NOT_FOUND}. */
    @GetMapping("/api/v1/internal/inventory/counterparties/{companyId}/{counterpartyId}")
    @PreAuthorize(Roles.SYSTEM_INTERNAL)
    public CounterpartyRefView counterparty(@PathVariable UUID companyId, @PathVariable UUID counterpartyId) {
        return CounterpartyRefView.of(service.require(companyId, counterpartyId));
    }
}
