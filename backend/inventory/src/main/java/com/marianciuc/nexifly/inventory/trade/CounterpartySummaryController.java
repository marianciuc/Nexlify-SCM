package com.marianciuc.nexifly.inventory.trade;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.partner.CounterpartyService;
import com.marianciuc.nexifly.inventory.trade.CounterpartySummaryDtos.CounterpartySummary;

/** Lives in {@code trade}: {@code partner} must not depend on it. */
@RestController
@RequestMapping("/api/v1/inventory/counterparties")
public class CounterpartySummaryController {

    private final CounterpartySummaryService service;

    public CounterpartySummaryController(CounterpartySummaryService service) {
        this.service = service;
    }

    @GetMapping("/{id}/summary")
    @PreAuthorize(Roles.TRADE_READ)
    public CounterpartySummary summary(@PathVariable String id) {
        return service.summary(CounterpartyService.id(id));
    }
}
