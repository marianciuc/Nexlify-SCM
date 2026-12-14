package com.marianciuc.nexifly.inventory.trade.sales;

import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.trade.sales.InvoiceSourceDtos.InvoiceSourceView;

/** Called by billing (system identity, hence the company in the path) before it issues an invoice. */
@RestController
public class InvoiceSourceController {

    private final InvoiceSourceService service;

    public InvoiceSourceController(InvoiceSourceService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/internal/inventory/sales-orders/{companyId}/{orderId}/invoice-source")
    @PreAuthorize(Roles.SYSTEM_INTERNAL)
    public InvoiceSourceView invoiceSource(@PathVariable UUID companyId, @PathVariable UUID orderId) {
        return service.snapshot(companyId, orderId);
    }
}
