package com.marianciuc.nexifly.billing.settlement;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceSettlementState;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.settlement.AllocationRules.OpenTarget;
import com.marianciuc.nexifly.billing.settlement.AllocationRules.Planned;
import com.marianciuc.nexifly.billing.settlement.AllocationTargets.AllocationRequest;
import com.marianciuc.nexifly.billing.settlement.AllocationTargets.LockedTargets;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.AllocateInput;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.AllocationInput;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.AllocationView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PaymentView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.ProposalRow;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.ReasonInput;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoice;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceRepository;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Allocation of payments to sales invoices and counter-payments (spec §5.7): rows in order, all or nothing; FIFO
 * auto-allocation; release; the allocations of an invoice; the proposal.
 *
 * <p>Every money method expects the company lock ({@link SettlementLock}) held by the caller; the public endpoints
 * ({@link #allocateExisting}, {@link #releaseById}) take it themselves. Invoice locks follow it
 * ({@link AllocationTargets#lockInvoices}). {@code settled_amount} and {@code allocated_amount} change only through
 * the versioned entities, never by a bare UPDATE.
 */
@Service
public class AllocationService {

    private final PaymentAllocationRepository allocations;
    private final PaymentEntryRepository entries;
    private final InvoiceRepository invoices;
    private final PurchaseInvoiceRepository purchases;
    private final AllocationTargets targets;
    private final SettlementLock lock;
    private final FinanceAuditLog audit;
    private final PaymentViews views;
    private final SettlementProperties properties;
    private final EntityManager em;
    private final java.time.Clock clock;

    public AllocationService(PaymentAllocationRepository allocations, PaymentEntryRepository entries,
                             InvoiceRepository invoices, PurchaseInvoiceRepository purchases,
                             AllocationTargets targets, SettlementLock lock,
                             FinanceAuditLog audit, PaymentViews views, SettlementProperties properties,
                             EntityManager em, java.time.Clock clock) {
        this.allocations = allocations;
        this.entries = entries;
        this.invoices = invoices;
        this.purchases = purchases;
        this.targets = targets;
        this.lock = lock;
        this.audit = audit;
        this.views = views;
        this.properties = properties;
        this.em = em;
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------ requests

    /**
     * Rows of a request: each amount validated as text (400 {@code VALIDATION_FAILED}, field
     * {@code allocations[i].amount}); a missing or unknown target type or a missing target id → 422
     * {@code ALLOCATION_TARGET_INVALID}. The caller bounds the number of rows ({@link PaymentRules#MAX_ALLOCATIONS}).
     */
    public static List<AllocationRequest> requests(List<AllocationInput> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<AllocationRequest> out = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            AllocationInput r = rows.get(i);
            int row = i;
            if (r == null) {
                throw SettlementErrors.allocationTargetInvalid("Allocation row " + i + " is empty");
            }
            BigDecimal amount = SettlementAmounts.positive(r.amount(), "allocations[" + i + "].amount");
            AllocationTargetType type = java.util.Arrays.stream(AllocationTargetType.values())
                    .filter(t -> t.name().equals(r.targetType())).findFirst().orElseThrow(() ->
                            SettlementErrors.allocationTargetInvalid("Allocation row " + row + ": targetType must be one of "
                                    + java.util.Arrays.toString(AllocationTargetType.values())));
            if (r.targetId() == null) {
                throw SettlementErrors.allocationTargetInvalid("Allocation row " + i + " has no targetId");
            }
            out.add(new AllocationRequest(type, r.targetId(), amount));
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------ allocate

    /** {@link #allocate(PaymentEntry, List, AllocationOrigin, LockedTargets)} after locking the targets. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<PaymentAllocation> allocate(PaymentEntry p, List<AllocationRequest> rows, AllocationOrigin origin) {
        requireAllocatable(p);
        return allocate(p, rows, origin, targets.lock(p, rows));
    }

    /**
     * Applies {@code rows} in order, each checked after the previous ones: {@code ≤ unallocated(p)} (409
     * {@code ALLOCATION_EXCEEDS_PAYMENT}); a sales invoice within the §5.2 table (wrong sign → 422
     * {@code ALLOCATION_TARGET_INVALID}, more than its room → 409 {@code ALLOCATION_EXCEEDS_OPEN}); a counter-payment
     * {@code ≤ unallocated(q)} (409 {@code ALLOCATION_EXCEEDS_OPEN}). Any refusal rolls back the whole transaction.
     * Updates {@code Invoice.settled} and {@code allocatedAmount} of both payments; audit {@code ALLOCATION_CREATED}.
     * {@code locked} must come from {@link AllocationTargets#lock} for these rows.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<PaymentAllocation> allocate(PaymentEntry p, List<AllocationRequest> rows, AllocationOrigin origin,
                                            LockedTargets locked) {
        return allocate(p, rows, origin, locked, null);
    }

    /** As above; every created row records {@code replaces} as its {@code replaces_allocation_id} (null: none). */
    private List<PaymentAllocation> allocate(PaymentEntry p, List<AllocationRequest> rows, AllocationOrigin origin,
                                             LockedTargets locked, UUID replaces) {
        requireAllocatable(p);
        List<PaymentAllocation> created = new ArrayList<>(rows.size());
        for (AllocationRequest r : rows) {
            BigDecimal amount = Amounts.scale(r.amount());
            String targetNumber;
            if (r.type() == AllocationTargetType.SALES_INVOICE) {
                Invoice inv = Objects.requireNonNull(locked.invoices().get(r.targetId()), "target not locked");
                BigDecimal room = AllocationRules.room(r.type(), p.getDirection(), InvoiceSettlementState.payable(inv),
                        InvoiceSettlementState.settled(inv)).orElseThrow(() -> SettlementErrors.allocationTargetInvalid(
                        "Invoice " + inv.getNumber() + " does not accept a payment " + p.getDirection()
                                + " (open " + Amounts.str(InvoiceSettlementState.open(inv)) + ")"));
                requireUnallocated(p, amount);
                if (AllocationRules.exceeds(amount, room)) {
                    throw SettlementErrors.allocationExceedsOpen("Invoice " + inv.getNumber(), amount, room);
                }
                inv.setSettled(Amounts.scale(inv.getSettled().add(
                        AllocationRules.settledDelta(r.type(), p.getDirection(), amount))));
                targetNumber = inv.getNumber();
            } else if (r.type() == AllocationTargetType.PURCHASE_INVOICE) {
                PurchaseInvoice pi = Objects.requireNonNull(locked.purchases().get(r.targetId()), "target not locked");
                BigDecimal room = AllocationRules.room(r.type(), p.getDirection(), pi.payable(), pi.getSettled())
                        .orElseThrow(() -> SettlementErrors.allocationTargetInvalid("Supplier invoice " + pi.getNumber()
                                + " does not accept a payment " + p.getDirection() + " (open "
                                + Amounts.str(pi.open()) + ")"));
                requireUnallocated(p, amount);
                if (AllocationRules.exceeds(amount, room)) {
                    throw SettlementErrors.allocationExceedsOpen("Supplier invoice " + pi.getNumber(), amount, room);
                }
                pi.setSettled(Amounts.scale(pi.getSettled().add(
                        AllocationRules.settledDelta(r.type(), p.getDirection(), amount))));
                targetNumber = pi.getNumber();
            } else if (r.type() == AllocationTargetType.PAYMENT) {
                PaymentEntry q = Objects.requireNonNull(locked.payments().get(r.targetId()), "target not loaded");
                requireUnallocated(p, amount);
                if (AllocationRules.exceeds(amount, q.unallocated())) {
                    throw SettlementErrors.allocationExceedsOpen("Payment " + q.getNumber(), amount, q.unallocated());
                }
                q.setAllocatedAmount(Amounts.scale(q.getAllocatedAmount().add(amount)));
                targetNumber = q.getNumber();
            } else {
                throw new IllegalStateException("Unknown allocation target " + r.type());
            }
            p.setAllocatedAmount(Amounts.scale(p.getAllocatedAmount().add(amount)));
            created.add(record(p, r, amount, origin, targetNumber, replaces));
        }
        em.flush();
        return created;
    }

    private PaymentAllocation record(PaymentEntry p, AllocationRequest r, BigDecimal amount, AllocationOrigin origin,
                                     String targetNumber, UUID replaces) {
        PaymentAllocation a = new PaymentAllocation();
        a.setId(UUID.randomUUID());
        a.setCompanyId(p.getCompanyId());
        a.setPaymentId(p.getId());
        a.setTargetType(r.type());
        switch (r.type()) {
            case SALES_INVOICE -> a.setInvoiceId(r.targetId());
            case PURCHASE_INVOICE -> a.setPurchaseInvoiceId(r.targetId());
            case PAYMENT -> a.setTargetPaymentId(r.targetId());
        }
        a.setAmount(amount);
        a.setOrigin(origin);
        a.setReplacesAllocationId(replaces);
        a.setCreatedAt(clock.instant());
        TenantContext.current().ifPresentOrElse(u -> {
            a.setCreatedBy(u.userId());
            a.setCreatedByEmail(email(u));
        }, () -> a.setCreatedByEmail(FinanceAuditLog.SYSTEM));
        allocations.save(a);
        Map<String, Object> d = details(p, a, targetNumber);
        if (replaces != null) {
            d.put("replacesAllocationId", replaces.toString());
        }
        audit.record(p.getCompanyId(), FinanceAuditLog.ALLOCATION_CREATED, FinanceAuditLog.ALLOCATION, a.getId(),
                p.getNumber(), d);
        return a;
    }

    private static Map<String, Object> details(PaymentEntry p, PaymentAllocation a, String targetNumber) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("paymentId", p.getId().toString());
        d.put("paymentNumber", p.getNumber());
        d.put("targetType", a.getTargetType().name());
        d.put("targetId", (a.getInvoiceId() != null ? a.getInvoiceId()
                : a.getPurchaseInvoiceId() != null ? a.getPurchaseInvoiceId() : a.getTargetPaymentId()).toString());
        d.put("targetNumber", targetNumber);
        d.put("amount", a.getAmount());
        d.put("origin", a.getOrigin().name());
        return d;
    }

    private static void requireAllocatable(PaymentEntry p) {
        if (p.getStatus() != EntryStatus.POSTED) {
            throw SettlementErrors.allocationTargetInvalid("Payment " + p.getNumber() + " is cancelled");
        }
        if (p.getPurpose() != PaymentPurpose.COUNTERPARTY) {
            throw SettlementErrors.allocationTargetInvalid("Payment " + p.getNumber()
                    + " is not a counterparty payment; only those can be allocated");
        }
    }

    private static void requireUnallocated(PaymentEntry p, BigDecimal amount) {
        if (AllocationRules.exceeds(amount, p.unallocated())) {
            throw SettlementErrors.allocationExceedsPayment(p.getNumber(), amount, p.unallocated());
        }
    }

    // ------------------------------------------------------------------------------------------ FIFO

    /** The FIFO rows for an existing payment's unallocated amount (spec §5.7.1). */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<AllocationRequest> autoPlan(PaymentEntry p) {
        return toRequests(plan(p.getCompanyId(), p.getCounterpartyId(), p.getDirection(), p.unallocated()),
                p.getDirection());
    }

    /** The FIFO rows for {@code amount} of a payment not yet posted (registration). */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<AllocationRequest> autoPlan(UUID company, UUID counterpartyId, PaymentDirection direction,
                                            BigDecimal amount) {
        return toRequests(plan(company, counterpartyId, direction, amount), direction);
    }

    /**
     * IN: the counterparty's {@code DIRECT} invoices with {@code open > 0} (never advances, never payments) by due date,
     * issue date, number. OUT: its registered supplier invoices with {@code open > 0}, the same order. One query over
     * open items only.
     */
    private List<Planned> plan(UUID company, UUID counterpartyId, PaymentDirection direction, BigDecimal amount) {
        if (counterpartyId == null || amount.signum() <= 0) {
            return List.of();
        }
        if (direction == PaymentDirection.OUT) {
            List<OpenTarget> items = em.createQuery("""
                            select p from PurchaseInvoice p
                            where p.companyId = :company and p.counterpartyId = :counterparty
                              and p.kind = 'INVOICE' and p.status = 'REGISTERED'
                              and p.gross + p.adjustments - p.settled > 0""", PurchaseInvoice.class)
                    .setParameter("company", company).setParameter("counterparty", counterpartyId)
                    .getResultList().stream()
                    .map(i -> new OpenTarget(i.getId(), i.getNumber(), i.getDueDate(), i.getIssueDate(), i.open()))
                    .toList();
            return AllocationRules.fifo(items, amount);
        }
        List<Invoice> open = em.createQuery("""
                        select i from Invoice i
                        where i.issuerCompanyId = :company and i.buyerCounterpartyId = :counterparty
                          and i.kind = :kind and i.status <> :cancelled
                          and i.gross - i.credited - i.settled > 0""", Invoice.class)
                .setParameter("company", company).setParameter("counterparty", counterpartyId)
                .setParameter("kind", InvoiceKind.DIRECT).setParameter("cancelled", InvoiceStatus.CANCELLED)
                .getResultList();
        List<OpenTarget> items = open.stream().map(i -> new OpenTarget(i.getId(), i.getNumber(),
                InvoiceSettlementState.dueDate(i),
                i.getIssuedAt() == null ? null : i.getIssuedAt().atZone(NexlifyTime.ZONE).toLocalDate(),
                InvoiceSettlementState.open(i))).toList();
        return AllocationRules.fifo(items, amount);
    }

    private static AllocationTargetType planTarget(PaymentDirection direction) {
        return direction == PaymentDirection.OUT ? AllocationTargetType.PURCHASE_INVOICE
                : AllocationTargetType.SALES_INVOICE;
    }

    private static List<AllocationRequest> toRequests(List<Planned> plan, PaymentDirection direction) {
        return plan.stream().map(x -> new AllocationRequest(planTarget(direction), x.targetId(), x.amount())).toList();
    }

    // ------------------------------------------------------------------------------------------ release

    /**
     * Releases a live allocation (spec §5.7.2): money goes back to the payment's {@code unallocated} and to the target
     * ({@code settled} of an invoice, {@code unallocated} of a counter-payment); the row stays as history with author,
     * time, {@code origin} and {@code reason}. Released already → 409 {@code ALLOCATION_ALREADY_RELEASED}. Takes the
     * target invoice's lock (the caller holds the company lock). Allowed for payments of a closed cash report: an
     * allocation does not change the register.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(PaymentAllocation a, AllocationOrigin origin, String reason) {
        if (a.getStatus() != AllocationStatus.LIVE) {
            throw SettlementErrors.allocationAlreadyReleased(a.getId());
        }
        if (a.getInvoiceId() != null) {
            targets.lockInvoices(List.of(invoices.findById(a.getInvoiceId()).orElseThrow()));
        }
        if (a.getPurchaseInvoiceId() != null) {
            targets.lockPurchaseInvoices(List.of(purchases.findById(a.getPurchaseInvoiceId()).orElseThrow()));
        }
        releaseLocked(a, origin, reason);
        em.flush();
    }

    /** {@link #release} once the target invoice (if any) is locked and re-read; does not flush. */
    private void releaseLocked(PaymentAllocation a, AllocationOrigin origin, String reason) {
        if (a.getStatus() != AllocationStatus.LIVE) {
            throw SettlementErrors.allocationAlreadyReleased(a.getId());
        }
        PaymentEntry p = entries.findById(a.getPaymentId()).orElseThrow();
        String targetNumber = switch (a.getTargetType()) {
            case SALES_INVOICE -> {
                Invoice inv = invoices.findById(a.getInvoiceId()).orElseThrow(); // managed: locked and refreshed
                inv.setSettled(Amounts.scale(inv.getSettled().subtract(
                        AllocationRules.settledDelta(AllocationTargetType.SALES_INVOICE, p.getDirection(), a.getAmount()))));
                yield inv.getNumber();
            }
            case PAYMENT -> {
                PaymentEntry q = entries.findById(a.getTargetPaymentId()).orElseThrow();
                q.setAllocatedAmount(Amounts.scale(q.getAllocatedAmount().subtract(a.getAmount())));
                yield q.getNumber();
            }
            case PURCHASE_INVOICE -> {
                PurchaseInvoice pi = purchases.findById(a.getPurchaseInvoiceId()).orElseThrow(); // managed: locked, refreshed
                pi.setSettled(Amounts.scale(pi.getSettled().subtract(
                        AllocationRules.settledDelta(AllocationTargetType.PURCHASE_INVOICE, p.getDirection(),
                                a.getAmount()))));
                yield pi.getNumber();
            }
        };
        p.setAllocatedAmount(Amounts.scale(p.getAllocatedAmount().subtract(a.getAmount())));
        a.setStatus(AllocationStatus.RELEASED);
        a.setReleasedAt(clock.instant());
        a.setReleaseReason(reason);
        a.setReleaseOrigin(origin);
        TenantContext.current().ifPresentOrElse(u -> {
            a.setReleasedBy(u.userId());
            a.setReleasedByEmail(email(u));
        }, () -> a.setReleasedByEmail(FinanceAuditLog.SYSTEM));
        allocations.save(a);
        Map<String, Object> d = details(p, a, targetNumber);
        d.put("origin", a.getOrigin().name());
        d.put("releaseOrigin", origin.name());
        d.put("reason", reason);
        audit.record(p.getCompanyId(), FinanceAuditLog.ALLOCATION_RELEASED, FinanceAuditLog.ALLOCATION, a.getId(),
                p.getNumber(), d);
    }

    /** Releases every live allocation of {@code p}, as source and as target, newest first (cancel, storno). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseAllOf(PaymentEntry p, AllocationOrigin origin, String reason) {
        releaseAll(allocations.findLiveTouchingPayment(p.getId()), origin, reason);
    }

    /** Releases every live allocation on a sales invoice, newest first (cancel of the invoice, Task 7). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseAllOnSalesInvoice(Invoice inv, AllocationOrigin origin, String reason) {
        targets.lockInvoices(List.of(inv));
        releaseAll(allocations.findLiveOnInvoice(inv.getId()), origin, reason);
    }

    /** Releases every live allocation on a supplier invoice, newest first (cancel of the invoice, Task 9). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseAllOnPurchaseInvoice(PurchaseInvoice inv, AllocationOrigin origin, String reason) {
        targets.lockPurchaseInvoices(List.of(inv));
        releaseAll(allocations.findLiveOnPurchaseInvoice(inv.getId()), origin, reason);
    }

    /**
     * The LIFO release of a correction (spec §5.8.2) on a sales invoice the caller holds the company lock for and has
     * locked and re-read ({@link AllocationTargets#lockInvoices}): each step releases its allocation with
     * {@code origin} and {@code reason}; a step with a remainder then re-creates it from the same payment on the same
     * invoice for the remainder, with {@code replaces_allocation_id} = the released row and the same {@code origin}.
     * Flushes once at the end.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseLifo(Invoice inv, List<LifoRelease.Step> steps, AllocationOrigin origin, String reason) {
        releaseLifo(steps, origin, reason, new LockedTargets(Map.of(inv.getId(), inv), Map.of()),
                AllocationTargetType.SALES_INVOICE, inv.getId(), inv.getNumber());
    }

    /** The same for a supplier invoice locked by {@link AllocationTargets#lockPurchaseInvoices}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseLifo(PurchaseInvoice inv, List<LifoRelease.Step> steps, AllocationOrigin origin, String reason) {
        releaseLifo(steps, origin, reason, new LockedTargets(Map.of(), Map.of(), Map.of(inv.getId(), inv)),
                AllocationTargetType.PURCHASE_INVOICE, inv.getId(), inv.getNumber());
    }

    private void releaseLifo(List<LifoRelease.Step> steps, AllocationOrigin origin, String reason, LockedTargets target,
                             AllocationTargetType type, UUID targetId, String targetNumber) {
        if (steps.isEmpty()) {
            return;
        }
        for (LifoRelease.Step s : steps) {
            PaymentAllocation a = allocations.findById(s.allocationId()).orElseThrow();
            if (!targetId.equals(type == AllocationTargetType.SALES_INVOICE ? a.getInvoiceId() : a.getPurchaseInvoiceId())) {
                throw new IllegalStateException("Allocation " + a.getId() + " is not on invoice " + targetNumber);
            }
            releaseLocked(a, origin, reason);
            if (s.remainder().signum() > 0) {
                PaymentEntry p = entries.findById(a.getPaymentId()).orElseThrow();
                allocate(p, List.of(new AllocationRequest(type, targetId, s.remainder())), origin, target, a.getId());
            }
        }
        em.flush();
    }

    /**
     * Keeps a sales invoice inside M1 after its payable changed (spec §5.8.2): when {@code settled} left
     * {@code [min(0, payable), max(0, payable)]} the live allocations of the matching direction are released newest
     * first by the excess, the last one re-created on its remainder. The caller holds the company lock and has locked
     * and re-read the invoice.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void restoreBounds(Invoice inv, String reason) {
        restoreBounds(AllocationTargetType.SALES_INVOICE, InvoiceSettlementState.payable(inv),
                InvoiceSettlementState.settled(inv), allocations.findLiveOnInvoice(inv.getId()),
                steps -> releaseLifo(inv, steps, AllocationOrigin.CORRECTION, reason));
    }

    /** The same rule for a supplier invoice ({@code payable = gross + adjustments}); OUT settles, IN refunds. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void restoreBounds(PurchaseInvoice inv, String reason) {
        restoreBounds(AllocationTargetType.PURCHASE_INVOICE, inv.payable(), Amounts.scale(inv.getSettled()),
                allocations.findLiveOnPurchaseInvoice(inv.getId()),
                steps -> releaseLifo(inv, steps, AllocationOrigin.CORRECTION, reason));
    }

    private void restoreBounds(AllocationTargetType type, BigDecimal payable, BigDecimal settled,
                               List<PaymentAllocation> liveNewestFirst,
                               java.util.function.Consumer<List<LifoRelease.Step>> release) {
        LifoRelease.Excess excess = LifoRelease.excess(payable, settled).orElse(null);
        if (excess == null) {
            return;
        }
        PaymentDirection direction = excess.direction(type);
        Map<UUID, PaymentEntry> payments = entries.findAllById(liveNewestFirst.stream()
                .map(PaymentAllocation::getPaymentId).distinct().toList()).stream()
                .collect(java.util.stream.Collectors.toMap(PaymentEntry::getId, java.util.function.Function.identity()));
        List<LifoRelease.LiveAllocation> candidates = liveNewestFirst.stream()
                .filter(a -> payments.get(a.getPaymentId()).getDirection() == direction)
                .map(a -> new LifoRelease.LiveAllocation(a.getId(), a.getAmount()))
                .toList();
        release.accept(LifoRelease.plan(candidates, excess.amount()));
    }

    private void releaseAll(List<PaymentAllocation> live, AllocationOrigin origin, String reason) {
        if (live.isEmpty()) {
            return;
        }
        Collection<UUID> invoiceIds = live.stream().map(PaymentAllocation::getInvoiceId).filter(Objects::nonNull)
                .distinct().toList();
        if (!invoiceIds.isEmpty()) {
            targets.lockInvoices(invoices.findAllById(invoiceIds)); // all invoice locks once, before any change
        }
        Collection<UUID> purchaseIds = live.stream().map(PaymentAllocation::getPurchaseInvoiceId)
                .filter(Objects::nonNull).distinct().toList();
        if (!purchaseIds.isEmpty()) {
            targets.lockPurchaseInvoices(purchases.findAllById(purchaseIds));
        }
        live.forEach(a -> releaseLocked(a, origin, reason));
        em.flush();
    }

    // ------------------------------------------------------------------------------------------ endpoints

    /**
     * {@code POST /payment-journal/{id}/allocations}: explicit rows or {@code autoAllocate} (both → 422
     * {@code ALLOCATION_TARGET_INVALID}; neither or more than 50 rows → 422 {@code PAYMENT_INPUT_INVALID}). Warnings
     * of the targets (cash limit on their payables, MPP) not acknowledged before → 422
     * {@code PAYMENT_WARNINGS_NOT_ACKNOWLEDGED}; acknowledged ones join the payment's set. An automatic plan that
     * finds nothing changes nothing.
     */
    @Transactional
    public PaymentView allocateExisting(UUID paymentId, AllocateInput in) {
        UUID company = TenantContext.requireCompanyId();
        AllocateInput input = in == null ? new AllocateInput(null, null, null) : in;
        int count = input.allocations() == null ? 0 : input.allocations().size();
        if (count > PaymentRules.MAX_ALLOCATIONS) {
            throw SettlementErrors.paymentInputInvalid(List.of(new FieldViolation("allocations",
                    SettlementErrors.PAYMENT_INPUT_INVALID, "At most " + PaymentRules.MAX_ALLOCATIONS + " allocation rows")));
        }
        List<AllocationRequest> explicit = requests(input.allocations());
        boolean auto = Boolean.TRUE.equals(input.autoAllocate());
        if (auto && !explicit.isEmpty()) {
            throw SettlementErrors.allocationTargetInvalid("autoAllocate and allocations exclude each other");
        }
        if (!auto && explicit.isEmpty()) {
            throw SettlementErrors.paymentInputInvalid(List.of(new FieldViolation("allocations",
                    SettlementErrors.PAYMENT_INPUT_INVALID, "Give allocation rows or autoAllocate")));
        }
        List<String> acknowledged = input.acknowledgedWarnings() == null ? List.of() : input.acknowledgedWarnings();
        if (acknowledged.size() > PaymentWarnings.ALL.size() * 2
                || !acknowledged.stream().allMatch(w -> w != null && PaymentWarnings.ALL.contains(w))) {
            throw SettlementErrors.paymentInputInvalid(List.of(new FieldViolation("acknowledgedWarnings",
                    SettlementErrors.PAYMENT_INPUT_INVALID, "Known warnings: " + PaymentWarnings.ALL)));
        }

        lock.lock(company);
        PaymentEntry p = entries.findByIdAndCompanyId(paymentId, company)
                .orElseThrow(() -> new NotFoundException("Payment " + paymentId));
        requireAllocatable(p);
        List<AllocationRequest> rows = auto ? autoPlan(p) : explicit;
        if (rows.isEmpty()) {
            return views.view(p);
        }
        LockedTargets locked = targets.lock(p, rows);
        SortedSet<String> raised = PaymentWarnings.of(p.getMethod(), hasText(p.getCounterpartyNip()), p.getAmount(),
                locked.payables(), locked.anySplitPayment(), properties.cashLimit());
        SortedSet<String> stored = new TreeSet<>(PaymentViews.warnings(p));
        SortedSet<String> fresh = new TreeSet<>(raised);
        fresh.removeAll(stored);
        if (!acknowledged.containsAll(fresh)) {
            throw SettlementErrors.warningsNotAcknowledged(fresh);
        }
        allocate(p, rows, auto ? AllocationOrigin.AUTO : AllocationOrigin.USER, locked);
        if (!fresh.isEmpty()) {
            stored.addAll(fresh);
            p.setAcknowledgedWarnings(String.join(",", stored));
            audit.record(company, FinanceAuditLog.WARNINGS_ACKNOWLEDGED, FinanceAuditLog.PAYMENT, p.getId(),
                    p.getNumber(), Map.of("warnings", List.copyOf(fresh)));
            em.flush();
        }
        return views.view(p);
    }

    /** {@code POST /payment-allocations/{id}/release}: reason required (400); the source payment's view. */
    @Transactional
    public PaymentView releaseById(UUID allocationId, ReasonInput in) {
        String reason = SettlementAmounts.reason(in == null ? null : in.reason());
        UUID company = TenantContext.requireCompanyId();
        lock.lock(company);
        PaymentAllocation a = allocations.findByIdAndCompanyId(allocationId, company)
                .orElseThrow(() -> new NotFoundException("Allocation " + allocationId));
        if (a.getStatus() == AllocationStatus.LIVE && a.getOrigin() == AllocationOrigin.STORNO) {
            throw SettlementErrors.allocationNotReleasable(a.getId());
        }
        release(a, AllocationOrigin.USER, reason);
        return views.view(entries.findById(a.getPaymentId()).orElseThrow());
    }

    /**
     * {@code GET /invoices/{id}/allocations}: live and released allocations of a direct invoice of the company,
     * newest first; another company's invoice or a marketplace invoice → 404.
     */
    @Transactional(readOnly = true)
    public List<AllocationView> forInvoice(UUID invoiceId) {
        UUID company = TenantContext.requireCompanyId();
        Invoice inv = invoices.findById(invoiceId)
                .filter(i -> company.equals(i.getIssuerCompanyId()) && i.getKind().isDirect())
                .orElseThrow(() -> new NotFoundException("Invoice " + invoiceId));
        return views.allocationViews(allocations.findOnInvoice(inv.getId()));
    }

    /**
     * {@code GET /settlements/counterparties/{id}/allocation-proposal}: the plan {@code autoAllocate} would make for a
     * payment of {@code amount} (validated as text, 400) in {@code direction} (400 when not IN/OUT); writes nothing.
     */
    @Transactional(readOnly = true)
    public List<ProposalRow> proposal(UUID counterpartyId, String direction, String amount) {
        UUID company = TenantContext.requireCompanyId();
        PaymentDirection dir;
        try {
            dir = PaymentDirection.valueOf(direction == null ? "" : direction.trim());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("direction must be IN or OUT");
        }
        BigDecimal value = SettlementAmounts.positive(amount, "amount");
        return plan(company, counterpartyId, dir, value).stream()
                .map(x -> new ProposalRow(planTarget(dir).name(), x.targetId().toString(), x.number(),
                        Amounts.str(x.amount()))).toList();
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }

    private static String email(CurrentUser u) {
        return u.email() != null && !u.email().isBlank() ? u.email() : String.valueOf(u.userId());
    }
}
