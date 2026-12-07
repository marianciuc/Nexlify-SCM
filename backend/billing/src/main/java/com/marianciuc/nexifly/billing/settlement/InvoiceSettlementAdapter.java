package com.marianciuc.nexifly.billing.settlement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SortedSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.invoice.AdvancePaymentRequest;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceSettlementPort;
import com.marianciuc.nexifly.billing.invoice.InvoiceSettlementState;
import com.marianciuc.nexifly.billing.settlement.AllocationTargets.AllocationRequest;
import com.marianciuc.nexifly.billing.settlement.LifoRelease.LiveAllocation;
import com.marianciuc.nexifly.billing.settlement.PaymentJournalService.NewEntry;
import com.marianciuc.nexifly.billing.settlement.PaymentJournalService.PartyData;
import com.marianciuc.nexifly.billing.settlement.cash.CashBook;
import com.marianciuc.nexifly.billing.settlement.cash.CashRegister;
import com.marianciuc.nexifly.billing.settlement.cash.CashRegisterRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The settlement side of direct invoices (spec §5.8, §5.12): the company lock, the payment of an advance invoice, the
 * LIFO release after a correction and the release before a cancel. {@code direct} reaches it only through
 * {@link InvoiceSettlementPort}.
 */
@Component
@RequiredArgsConstructor
public class InvoiceSettlementAdapter implements InvoiceSettlementPort {

    private final SettlementLock lock;
    private final AllocationTargets targets;
    private final AllocationService allocationService;
    private final PaymentAllocationRepository allocations;
    private final PaymentEntryRepository entries;
    private final PaymentJournalService journal;
    private final CashRegisterRepository registers;
    private final CashBook book;
    private final SettlementProperties properties;

    /**
     * At most this many acknowledged warnings, as {@code PaymentRules} allows for a payment: every known warning,
     * repeated once (a client resending the list with duplicates is harmless; an unbounded list is not).
     */
    private static final int MAX_ACKNOWLEDGED = PaymentWarnings.ALL.size() * 2;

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

    // ------------------------------------------------------------------------------------------ advance invoices

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public AdvancePaymentRequest.Resolved resolveAdvancePayment(UUID companyId, UUID counterpartyId,
                                                                BigDecimal amountGross, AdvancePaymentRequest request,
                                                                LocalDate requestedPaidAt) {
        // direct refuses a snapshot without a counterparty id (503) before the lock; this is the last line
        Objects.requireNonNull(counterpartyId, "the order's counterparty id");
        AdvancePaymentRequest.Resolved resolved;
        if (request.newPayment()) {
            resolved = new AdvancePaymentRequest.Resolved(checkNewPayment(companyId, request), request.method());
        } else {
            PaymentEntry p = checkExistingPayment(companyId, counterpartyId, amountGross, request.paymentId());
            resolved = new AdvancePaymentRequest.Resolved(p.getPaymentDate(), p.getMethod().name());
        }
        if (requestedPaidAt != null && !requestedPaidAt.equals(resolved.paidAt())) {
            throw AdvancePaymentRequest.invalid("paidAt " + requestedPaidAt + " differs from the payment date "
                    + resolved.paidAt());
        }
        return resolved;
    }

    /** An existing payment the ZAL may rest on: posted, IN, of the counterparty, with enough unallocated money. */
    private PaymentEntry checkExistingPayment(UUID company, UUID counterpartyId, BigDecimal amount, UUID paymentId) {
        PaymentEntry p = entries.findByIdAndCompanyId(paymentId, company).orElseThrow(() ->
                AdvancePaymentRequest.invalid("Payment " + paymentId + " is not a payment of the company"));
        if (p.getStatus() != EntryStatus.POSTED) {
            throw AdvancePaymentRequest.invalid("Payment " + p.getNumber() + " is cancelled");
        }
        if (p.getDirection() != PaymentDirection.IN) {
            throw AdvancePaymentRequest.invalid("Payment " + p.getNumber() + " is not an incoming payment");
        }
        if (p.getPurpose() != PaymentPurpose.COUNTERPARTY || !p.getCounterpartyId().equals(counterpartyId)) {
            throw AdvancePaymentRequest.invalid("Payment " + p.getNumber() + " is not a payment of the order's buyer");
        }
        if (AllocationRules.exceeds(Amounts.scale(amount), p.unallocated())) {
            throw AdvancePaymentRequest.invalid("Payment " + p.getNumber() + " has " + Amounts.str(p.unallocated())
                    + " unallocated, less than the advance " + Amounts.str(amount));
        }
        return p;
    }

    /** The fields of a payment registered with the ZAL; returns its date. Cash: the register's own codes. */
    private LocalDate checkNewPayment(UUID company, AdvancePaymentRequest r) {
        PaymentMethod method = Arrays.stream(PaymentMethod.values())
                .filter(m -> m.name().equals(r.method())).findFirst().orElseThrow(() ->
                        AdvancePaymentRequest.invalid("payment.method must be one of "
                                + Arrays.toString(PaymentMethod.values())));
        LocalDate today = book.today();
        if (r.date() == null || r.date().isAfter(today)) {
            throw AdvancePaymentRequest.invalid("payment.date is required and must not be after " + today);
        }
        boolean cash = method == PaymentMethod.CASH;
        if (cash != (r.registerId() != null)) {
            throw AdvancePaymentRequest.invalid(cash ? "A cash payment needs payment.registerId"
                    : "Only a cash payment has a payment.registerId");
        }
        String reference = trimmed(r.bankReference());
        if (reference != null && (method != PaymentMethod.BANK_TRANSFER
                || reference.length() > PaymentRules.BANK_REFERENCE_MAX)) {
            throw AdvancePaymentRequest.invalid("payment.bankReference: a bank transfer only, at most "
                    + PaymentRules.BANK_REFERENCE_MAX + " characters");
        }
        List<String> acknowledged = r.acknowledgedWarnings();
        if (acknowledged != null && (acknowledged.size() > MAX_ACKNOWLEDGED
                || !acknowledged.stream().allMatch(w -> w != null && PaymentWarnings.ALL.contains(w)))) {
            throw AdvancePaymentRequest.invalid("payment.acknowledgedWarnings: known warnings are " + PaymentWarnings.ALL);
        }
        if (cash) {
            CashRegister register = registers.findByIdAndCompanyId(r.registerId(), company).orElseThrow(() ->
                    AdvancePaymentRequest.invalid("Cash register " + r.registerId() + " is not a register of the company"));
            if (CashRegister.ARCHIVED.equals(register.getStatus())) {
                throw SettlementErrors.registerArchived(register.getCode());
            }
            book.requireDateInOpenPeriod(register, r.date());
        } else if (r.date().isBefore(PaymentRules.MIN_DATE)) {
            throw AdvancePaymentRequest.invalid("payment.date must not be before " + PaymentRules.MIN_DATE);
        }
        if (reference != null && entries.existsByCompanyIdAndBankReferenceAndStatus(company, reference, EntryStatus.POSTED)) {
            throw SettlementErrors.duplicateReference(reference);
        }
        return r.date();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID attachAdvancePayment(Invoice advance, AdvancePaymentRequest request, BigDecimal orderGross) {
        UUID company = advance.getIssuerCompanyId();
        BigDecimal gross = Amounts.scale(advance.getGross());
        PaymentEntry payment;
        if (request.newPayment()) {
            payment = registerAdvancePayment(advance, request, gross, orderGross);
        } else { // decision 5: linking money already received raises no warnings
            payment = checkExistingPayment(company, advance.getBuyerCounterpartyId(), gross, request.paymentId());
        }
        allocationService.allocate(payment, List.of(new AllocationRequest(AllocationTargetType.SALES_INVOICE,
                advance.getId(), gross)), AllocationOrigin.ADVANCE_INVOICE);
        return payment.getId();
    }

    /**
     * Posts the payment of a ZAL (KP for CASH, PB otherwise) for its gross, the party copied from the ZAL's buyer. The
     * cash limit counts the transaction (art. 19 Prawo przedsiębiorców): the order's gross is its target payable.
     */
    private PaymentEntry registerAdvancePayment(Invoice advance, AdvancePaymentRequest r, BigDecimal gross,
                                                BigDecimal orderGross) {
        UUID company = advance.getIssuerCompanyId();
        PaymentMethod method = PaymentMethod.valueOf(r.method());
        CashRegister register = method == PaymentMethod.CASH
                ? registers.findByIdAndCompanyId(r.registerId(), company).orElseThrow(() -> new IllegalStateException(
                        "Cash register " + r.registerId() + " vanished under the company lock")) : null;
        boolean hasNip = advance.getBuyerNip() != null && !advance.getBuyerNip().isBlank();
        SortedSet<String> warnings = PaymentWarnings.of(method, hasNip, gross, List.of(orderGross),
                advance.isSplitPayment(), properties.cashLimit());
        List<String> acknowledged = r.acknowledgedWarnings() == null ? List.of() : r.acknowledgedWarnings();
        if (!acknowledged.containsAll(warnings)) {
            throw SettlementErrors.warningsNotAcknowledged(warnings);
        }
        String reference = trimmed(r.bankReference());
        try {
            return journal.post(new NewEntry(company, PaymentDirection.IN, method, PaymentPurpose.COUNTERPARTY, gross,
                    r.date(), register, new PartyData(advance.getBuyerCounterpartyId(), advance.getBuyerName(),
                    advance.getBuyerNip(), advance.getBuyerAddress()), null, "Zaliczka " + advance.getNumber(),
                    reference, false, warnings, null));
        } catch (DataIntegrityViolationException e) {
            if (reference != null && String.valueOf(e.getMessage()).contains("uq_pe_bank_reference")) {
                throw SettlementErrors.duplicateReference(reference); // second line behind the check under the lock
            }
            throw e;
        }
    }

    private static String trimmed(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String reason(Invoice original, BigDecimal payable) {
        return "Korekta faktury " + original.getNumber() + ": do zapłaty " + Amounts.str(payable);
    }
}
