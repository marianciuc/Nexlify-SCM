package com.marianciuc.nexifly.billing.settlement.web;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.settlement.AllocationService;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.AllocateInput;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.AllocationView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PaymentView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.ProposalRow;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.ReasonInput;
import com.marianciuc.nexifly.billing.settlement.SettlementRoles;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Allocations (spec §5.7, §7.2, §7.3): allocate an existing payment, release, the allocations of a direct invoice and
 * the FIFO proposal. Another company's payment, allocation or invoice → 404 {@code NOT_FOUND}. The POSTs honour
 * {@code Idempotency-Key}.
 */
@RestController
@RequestMapping("/api/v1/billing")
@RequiredArgsConstructor
public class AllocationController {

    private final AllocationService service;

    @PostMapping("/payment-journal/{id}/allocations")
    @PreAuthorize(SettlementRoles.OPERATE)
    public PaymentView allocatePayment(@PathVariable UUID id, @RequestBody(required = false) AllocateInput input) {
        return service.allocateExisting(id, input);
    }

    /** Reason required (400); the view of the allocation's source payment. */
    @PostMapping("/payment-allocations/{id}/release")
    @PreAuthorize(SettlementRoles.OPERATE)
    public PaymentView releaseAllocation(@PathVariable UUID id, @RequestBody(required = false) ReasonInput input) {
        return service.releaseById(id, input);
    }

    /** Live and released allocations of a direct invoice, newest first. */
    @GetMapping("/invoices/{id}/allocations")
    @PreAuthorize(SettlementRoles.INVOICE_ALLOCATIONS_READ)
    public List<AllocationView> invoiceAllocations(@PathVariable UUID id) {
        return service.forInvoice(id);
    }

    /** What {@code autoAllocate} would do for a payment of {@code amount} (validated as text: 400); writes nothing. */
    @GetMapping("/settlements/counterparties/{counterpartyId}/allocation-proposal")
    @PreAuthorize(SettlementRoles.OPERATE)
    public List<ProposalRow> allocationProposal(@PathVariable UUID counterpartyId,
                                                @RequestParam(required = false) String direction,
                                                @RequestParam(required = false) String amount) {
        return service.proposal(counterpartyId, direction, amount);
    }
}
