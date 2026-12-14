package com.marianciuc.nexifly.billing.invoice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the direct-invoice module asks of settlements (WS-4 spec §5.8, §5.12), implemented by the settlement module so
 * that {@code direct} never imports it. Every method runs in the caller's transaction.
 *
 * <p>Lock order everywhere: {@link #lockCompany} first, then the invoice's {@code OrderLock}, then the rows are re-read.
 * No HTTP call may happen once {@link #lockCompany} returned: callers ask inventory (and users) before it.
 */
public interface InvoiceSettlementPort {

    /** The company's money lock (one transaction-scoped advisory lock per company); always the first lock taken. */
    @Transactional(propagation = Propagation.MANDATORY)
    void lockCompany(UUID companyId);

    /**
     * Called after every change of {@code original.credited} (a correction issued or cancelled), with the change still
     * pending in the persistence context. Keeps {@code settled} inside {@code [min(0, payable), max(0, payable)]} by
     * releasing the newest allocations first (LIFO), the last one touched re-created on its remainder.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void payableChanged(Invoice original);

    /** Called before a direct invoice changes to CANCELLED: releases every live allocation on it. */
    @Transactional(propagation = Propagation.MANDATORY)
    void beforeCancelled(Invoice invoice);

    /**
     * Checks the payment of a new advance invoice before its number is taken and returns its date (the ZAL's
     * {@code advance_paid_at}, its sale date) and method (the ZAL's form of payment follows it). Existing payment: posted, IN, of purpose COUNTERPARTY, of
     * {@code counterpartyId}, with {@code unallocated ≥ amountGross}. New payment: a known method, a date not after
     * today (cash: an active register of the company, the date in its open period — their {@code CASH_*} codes; other
     * methods: not before 2000-01-01), register and bank reference only where they belong. {@code requestedPaidAt}, when
     * given, must equal the payment date. Anything else → 422 {@link AdvancePaymentRequest#INVALID}. The caller holds
     * the company lock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    AdvancePaymentRequest.Resolved resolveAdvancePayment(UUID companyId, UUID counterpartyId, BigDecimal amountGross,
                                                         AdvancePaymentRequest request, LocalDate requestedPaidAt);

    /**
     * Allocates the whole gross of the just saved {@code advance} from its payment (origin {@code ADVANCE_INVOICE}), so
     * the ZAL is PAID at once. A new payment is first registered (KP for CASH, PB otherwise) after its warnings are
     * acknowledged: {@code CASH_LIMIT} with {@code orderGross} as the transaction's value, {@code SPLIT_PAYMENT} for an
     * MPP advance not paid by transfer. An existing payment raises no warnings (plan decision 5). Returns the payment
     * id. Any refusal rolls back the invoice and its number with it.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    UUID attachAdvancePayment(Invoice advance, AdvancePaymentRequest request, BigDecimal orderGross);
}
