package com.marianciuc.nexifly.billing.settlement;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceSettlementPort;
import com.marianciuc.nexifly.billing.invoice.InvoiceSettlementState;
import com.marianciuc.nexifly.billing.settlement.LifoRelease.LiveAllocation;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The settlement side of direct invoices (spec §5.8.2, §5.8.3, §5.12): the company lock, the LIFO release after a
 * correction and the release before a cancel. {@code direct} reaches it only through {@link InvoiceSettlementPort}.
 */
@Component
@RequiredArgsConstructor
public class InvoiceSettlementAdapter implements InvoiceSettlementPort {

    private final SettlementLock lock;
    private final AllocationTargets targets;
    private final AllocationService allocationService;
    private final PaymentAllocationRepository allocations;
    private final PaymentEntryRepository entries;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockCompany(UUID companyId) {
        lock.lock(companyId);
    }

    /**
     * Keeps {@code settled} inside {@code [min(0, payable), max(0, payable)]} (M1): above {@code max(0, payable)} the
     * live IN allocations are released newest first ({@code created_at}, then id) by the excess; below
     * {@code min(0, payable)} the live OUT allocations by the shortfall. The last one touched is re-created on its
     * remainder ({@code replaces_allocation_id}); every row carries origin {@code CORRECTION}. Inside the interval
     * nothing happens (an increasing correction leaves {@code open} to grow). The invoice is locked again (re-entrant)
     * and re-read after the pending change is flushed, so nothing of the caller's transaction is lost.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void payableChanged(Invoice original) {
        if (!InvoiceSettlementState.isItem(original)) {
            return;
        }
        targets.lockInvoices(List.of(original));
        BigDecimal payable = InvoiceSettlementState.payable(original);
        BigDecimal settled = InvoiceSettlementState.settled(original);
        BigDecimal high = payable.max(Amounts.ZERO);
        BigDecimal low = payable.min(Amounts.ZERO);
        PaymentDirection direction;
        BigDecimal excess;
        if (settled.compareTo(high) > 0) {
            direction = PaymentDirection.IN;
            excess = settled.subtract(high);
        } else if (settled.compareTo(low) < 0) {
            direction = PaymentDirection.OUT;
            excess = low.subtract(settled);
        } else {
            return;
        }
        List<PaymentAllocation> live = allocations.findLiveOnInvoice(original.getId()); // newest first
        Map<UUID, PaymentEntry> payments = entries.findAllById(live.stream().map(PaymentAllocation::getPaymentId)
                .distinct().toList()).stream().collect(Collectors.toMap(PaymentEntry::getId, Function.identity()));
        List<LiveAllocation> candidates = live.stream()
                .filter(a -> payments.get(a.getPaymentId()).getDirection() == direction)
                .map(a -> new LiveAllocation(a.getId(), a.getAmount()))
                .toList();
        allocationService.releaseLifo(original, LifoRelease.plan(candidates, excess), AllocationOrigin.CORRECTION,
                reason(original, payable));
    }

    /** Releases every live allocation of a VAT, settlement or advance invoice before it is cancelled (origin {@code INVOICE_CANCELLED}). */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void beforeCancelled(Invoice invoice) {
        if (invoice.getKind() != InvoiceKind.DIRECT && invoice.getKind() != InvoiceKind.ADVANCE) {
            return; // pro formas and corrections are never allocation targets
        }
        allocationService.releaseAllOnSalesInvoice(invoice, AllocationOrigin.INVOICE_CANCELLED,
                "Anulowanie faktury " + invoice.getNumber());
    }

    private static String reason(Invoice original, BigDecimal payable) {
        return "Korekta faktury " + original.getNumber() + ": do zapłaty " + Amounts.str(payable);
    }
}
