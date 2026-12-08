package com.marianciuc.nexifly.billing.settlement.web;

import java.time.LocalDate;
import java.util.UUID;

import com.marianciuc.nexifly.billing.settlement.SettlementDtos.ReasonInput;
import com.marianciuc.nexifly.billing.settlement.SettlementRoles;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceDtos.PurchaseCorrectionInput;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceDtos.PurchaseInvoiceInput;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceDtos.PurchaseInvoiceSummary;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceDtos.PurchaseInvoiceView;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceService;
import com.marianciuc.nexifly.commons.web.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The supplier invoice register (spec §7.4). Another company's id → 404 {@code NOT_FOUND}. The POSTs honour
 * {@code Idempotency-Key}. A purchaser reads and registers invoices but sees no payment and cannot pay.
 */
@RestController
@RequestMapping("/api/v1/billing/purchase-invoices")
@RequiredArgsConstructor
public class PurchaseInvoiceController {

    private static final int MAX_PAGE_SIZE = 100;

    private final PurchaseInvoiceService service;

    @GetMapping
    @PreAuthorize(SettlementRoles.PAYABLES_READ)
    public PageResponse<PurchaseInvoiceSummary> listPurchaseInvoices(
            @RequestParam(required = false) UUID counterpartyId,
            @RequestParam(required = false) String paymentStatus,
            @RequestParam(required = false) Boolean overdue,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return service.list(counterpartyId, paymentStatus, overdue, from, to, q,
                PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, MAX_PAGE_SIZE)));
    }

    @PostMapping
    @PreAuthorize(SettlementRoles.PAYABLES)
    public ResponseEntity<PurchaseInvoiceView> registerPurchaseInvoice(@RequestBody PurchaseInvoiceInput input) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.register(input));
    }

    @GetMapping("/{id}")
    @PreAuthorize(SettlementRoles.PAYABLES_READ)
    public PurchaseInvoiceView getPurchaseInvoice(@PathVariable UUID id) {
        return service.get(id);
    }

    /** Amounts and MPP only without live allocations (409 {@code PURCHASE_INVOICE_HAS_ALLOCATIONS}). */
    @PutMapping("/{id}")
    @PreAuthorize(SettlementRoles.PAYABLES)
    public PurchaseInvoiceView updatePurchaseInvoice(@PathVariable UUID id, @RequestBody PurchaseInvoiceInput input) {
        return service.update(id, input);
    }

    /** 201 with the corrected (original) invoice. */
    @PostMapping("/{id}/corrections")
    @PreAuthorize(SettlementRoles.PAYABLES)
    public ResponseEntity<PurchaseInvoiceView> correctPurchaseInvoice(@PathVariable UUID id,
                                                       @RequestBody PurchaseCorrectionInput input) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.correct(id, input));
    }

    /** Reason required (400); releases the live allocations and cancels the live corrections. */
    @PostMapping("/{id}/cancel")
    @PreAuthorize(SettlementRoles.PAYABLES)
    public PurchaseInvoiceView cancelPurchaseInvoice(@PathVariable UUID id, @RequestBody(required = false) ReasonInput input) {
        return service.cancel(id, input);
    }
}
