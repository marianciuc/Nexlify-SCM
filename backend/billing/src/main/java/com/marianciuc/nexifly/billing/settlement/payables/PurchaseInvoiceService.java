package com.marianciuc.nexifly.billing.settlement.payables;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.settlement.AllocationOrigin;
import com.marianciuc.nexifly.billing.settlement.AllocationService;
import com.marianciuc.nexifly.billing.settlement.AllocationTargets;
import com.marianciuc.nexifly.billing.settlement.CounterpartyRefs;
import com.marianciuc.nexifly.billing.settlement.CounterpartyRefs.CounterpartyRef;
import com.marianciuc.nexifly.billing.settlement.CounterpartySnapshot;
import com.marianciuc.nexifly.billing.settlement.FinanceAuditLog;
import com.marianciuc.nexifly.billing.settlement.InventoryRefsClient;
import com.marianciuc.nexifly.billing.settlement.InventoryRefsClient.PurchaseOrderData;
import com.marianciuc.nexifly.billing.settlement.PaymentAllocationRepository;
import com.marianciuc.nexifly.billing.settlement.SettlementAmounts;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.ReasonInput;
import com.marianciuc.nexifly.billing.settlement.SettlementErrors;
import com.marianciuc.nexifly.billing.settlement.SettlementLock;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceDtos.PurchaseCorrectionInput;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceDtos.PurchaseInvoiceInput;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceDtos.PurchaseInvoiceSummary;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceDtos.PurchaseInvoiceView;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceRules.Money;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.web.PageResponse;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The supplier invoice register (spec §5.10, §7.4): register, edit, supplier corrections, cancel, read and list.
 *
 * <p>Inventory is asked (supplier, purchase order) <b>before</b> any transaction or lock, never under the company lock.
 * Every write then takes {@link SettlementLock} first, row locks next ({@link AllocationTargets#lockPurchaseInvoices}),
 * and changes {@code adjustments} and {@code settled} only through the versioned entity. A correction or its
 * cancellation re-applies the M1 bound rule through {@link AllocationService#restoreBounds} — the same code that
 * serves corrections of sales invoices.
 */
@Service
public class PurchaseInvoiceService {

    private static final int Q_MAX = 100;
    /** Largest |adjustments| the NUMERIC(15,2) column and the 13-digit input pattern can hold together. */
    private static final BigDecimal ADJUSTMENTS_MAX = new BigDecimal("9999999999999.99");

    private final PurchaseInvoiceRepository repository;
    private final PaymentAllocationRepository allocationRows;
    private final CounterpartyRefs counterparties;
    private final InventoryRefsClient inventory;
    private final SettlementLock lock;
    private final AllocationService allocations;
    private final AllocationTargets targets;
    private final FinanceAuditLog audit;
    private final PurchaseInvoiceViews views;
    private final EntityManager em;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final TransactionTemplate readOnly;

    public PurchaseInvoiceService(PurchaseInvoiceRepository repository, PaymentAllocationRepository allocationRows,
                                  CounterpartyRefs counterparties, InventoryRefsClient inventory, SettlementLock lock,
                                  AllocationService allocations, AllocationTargets targets, FinanceAuditLog audit,
                                  PurchaseInvoiceViews views, EntityManager em, Clock clock,
                                  PlatformTransactionManager transactions) {
        this.repository = repository;
        this.allocationRows = allocationRows;
        this.counterparties = counterparties;
        this.inventory = inventory;
        this.lock = lock;
        this.allocations = allocations;
        this.targets = targets;
        this.audit = audit;
        this.views = views;
        this.em = em;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactions);
        this.readOnly = new TransactionTemplate(transactions);
        this.readOnly.setReadOnly(true);
    }

    // ------------------------------------------------------------------------------------------ register

    /** Not transactional itself: the inventory calls run before the transaction (and the company lock) open. */
    public PurchaseInvoiceView register(PurchaseInvoiceInput in) {
        UUID company = TenantContext.requireCompanyId();
        Money money = validated(in);
        CounterpartySnapshot supplier = supplier(company, in.counterpartyId());
        Optional<PurchaseOrderData> order = order(company, in.purchaseOrderId(), in.counterpartyId());
        LocalDate due = in.dueDate() != null ? in.dueDate()
                : PurchaseInvoiceRules.defaultDue(in.issueDate(), supplier.getPaymentTermDays());
        String number = in.number().trim();
        try {
            return transaction.execute(status -> {
                lock.lock(company);
                requireNumberFree(company, in.counterpartyId(), number, null);
                PurchaseInvoice p = new PurchaseInvoice();
                p.setId(UUID.randomUUID());
                p.setCompanyId(company);
                p.setKind(PurchaseInvoice.INVOICE);
                p.setCounterpartyId(in.counterpartyId());
                p.setCounterpartyName(supplier.getName());
                p.setCounterpartyNip(supplier.getNip());
                p.setNumber(number);
                apply(p, in, money, due, order);
                stampCreated(p);
                repository.saveAndFlush(p);
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("kind", p.getKind());
                d.put("counterpartyId", p.getCounterpartyId().toString());
                d.put("counterpartyName", p.getCounterpartyName());
                d.put("gross", p.getGross());
                d.put("issueDate", p.getIssueDate().toString());
                d.put("dueDate", p.getDueDate().toString());
                audit.record(company, FinanceAuditLog.PURCHASE_INVOICE_REGISTERED, FinanceAuditLog.PURCHASE_INVOICE,
                        p.getId(), p.getNumber(), d);
                return views.view(p);
            });
        } catch (DataIntegrityViolationException e) {
            throw duplicateOr(e, number);
        }
    }

    // ------------------------------------------------------------------------------------------ update

    /**
     * Number, KSeF number, dates, note and purchase order always; net, VAT, gross and MPP only without live
     * allocations (409 {@code PURCHASE_INVOICE_HAS_ALLOCATIONS}). The supplier cannot change.
     */
    public PurchaseInvoiceView update(UUID id, PurchaseInvoiceInput in) {
        UUID company = TenantContext.requireCompanyId();
        Money money = validated(in);
        record Stored(UUID counterpartyId, UUID orderId) {
        }
        Stored stored = readOnly.execute(s -> {
            PurchaseInvoice p = repository.findByIdAndCompanyId(id, company)
                    .orElseThrow(() -> new NotFoundException("Supplier invoice " + id));
            requireRegistered(p); // before any other check, whatever the input says
            return new Stored(p.getCounterpartyId(), p.getPurchaseOrderId());
        });
        if (!stored.counterpartyId().equals(in.counterpartyId())) {
            throw SettlementErrors.purchaseInvoiceInvalid("counterpartyId",
                    "The supplier of a registered document cannot change; cancel it and register it again");
        }
        Optional<PurchaseOrderData> order = in.purchaseOrderId() != null && !in.purchaseOrderId().equals(stored.orderId())
                ? order(company, in.purchaseOrderId(), stored.counterpartyId()) : Optional.empty();
        String number = in.number().trim();
        try {
            return transaction.execute(status -> {
                lock.lock(company);
                PurchaseInvoice p = repository.findByIdAndCompanyId(id, company)
                        .orElseThrow(() -> new NotFoundException("Supplier invoice " + id));
                requireRegistered(p);
                if (!p.isInvoice()) {
                    throw SettlementErrors.purchaseInvoiceInvalid("id", "A supplier correction cannot be edited; cancel it"
                            + " and register it again");
                }
                targets.lockPurchaseInvoices(List.of(p));
                if (!p.getCounterpartyId().equals(in.counterpartyId())) {
                    throw SettlementErrors.purchaseInvoiceInvalid("counterpartyId", "The supplier cannot change");
                }
                Optional<PurchaseOrderData> orderNow = in.purchaseOrderId() == null ? Optional.empty()
                        : in.purchaseOrderId().equals(p.getPurchaseOrderId()) ? Optional.empty() : order;
                if (in.purchaseOrderId() != null && !in.purchaseOrderId().equals(p.getPurchaseOrderId())
                        && orderNow.isEmpty()) {
                    throw SettlementErrors.purchaseInvoiceInvalid("purchaseOrderId",
                            "The purchase order changed meanwhile; send the request again");
                }
                if (!number.equals(p.getNumber())) {
                    requireNumberFree(company, p.getCounterpartyId(), number, p.getId());
                }
                boolean amountsChanged = p.getNet().compareTo(money.net()) != 0 || p.getVat().compareTo(money.vat()) != 0
                        || p.getGross().compareTo(money.gross()) != 0
                        || p.isSplitPayment() != Boolean.TRUE.equals(in.splitPayment());
                if (amountsChanged && !allocationRows.findLiveOnPurchaseInvoice(p.getId()).isEmpty()) {
                    throw SettlementErrors.purchaseInvoiceHasAllocations(p.getNumber());
                }
                Map<String, Object> before = snapshot(p);
                // no due date in the request keeps the stored one (the default applies at registration only)
                LocalDate due = in.dueDate() != null ? in.dueDate() : p.getDueDate();
                if (due.isBefore(in.issueDate())) {
                    throw SettlementErrors.purchaseInvoiceInvalid("dueDate",
                            "The stored due date " + due + " is before the new issue date; give a due date");
                }
                p.setNumber(number);
                apply(p, in, money, due, orderNow);
                p.setUpdatedAt(clock.instant());
                TenantContext.current().ifPresent(u -> {
                    p.setUpdatedBy(u.userId());
                    p.setUpdatedByEmail(email(u));
                });
                repository.saveAndFlush(p);
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("before", before);
                d.put("after", snapshot(p));
                audit.record(company, FinanceAuditLog.PURCHASE_INVOICE_UPDATED, FinanceAuditLog.PURCHASE_INVOICE,
                        p.getId(), p.getNumber(), d);
                return views.view(p);
            });
        } catch (DataIntegrityViolationException e) {
            throw duplicateOr(e, number);
        }
    }

    private static Map<String, Object> snapshot(PurchaseInvoice p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("number", p.getNumber());
        m.put("ksefNumber", p.getKsefNumber());
        m.put("issueDate", String.valueOf(p.getIssueDate()));
        m.put("receivedDate", p.getReceivedDate() == null ? null : p.getReceivedDate().toString());
        m.put("dueDate", String.valueOf(p.getDueDate()));
        m.put("net", Amounts.str(p.getNet()));
        m.put("vat", Amounts.str(p.getVat()));
        m.put("gross", Amounts.str(p.getGross()));
        m.put("splitPayment", p.isSplitPayment());
        m.put("purchaseOrderNumber", p.getPurchaseOrderNumber());
        m.put("note", p.getNote());
        return m;
    }

    // ------------------------------------------------------------------------------------------ correction

    /**
     * A supplier's correction (signed amounts, reason): a {@code CORRECTION} row, the original's {@code adjustments}
     * grow by its gross, then the M1 bound rule mirrored (OUT payments are released newest first when the payable falls
     * below what was paid, IN refunds when it rises above what was refunded). 201 with the original.
     */
    @Transactional
    public PurchaseInvoiceView correct(UUID id, PurchaseCorrectionInput in) {
        UUID company = TenantContext.requireCompanyId();
        List<FieldViolation> violations = PurchaseInvoiceRules.checkCorrection(in, today());
        if (!violations.isEmpty()) {
            throw SettlementErrors.purchaseInvoiceInvalid(violations);
        }
        Money money = PurchaseInvoiceRules.money(in.net(), in.vat(), in.gross());
        String number = in.number().trim();
        lock.lock(company);
        PurchaseInvoice original = repository.findByIdAndCompanyId(id, company)
                .orElseThrow(() -> new NotFoundException("Supplier invoice " + id));
        requireRegistered(original);
        if (!original.isInvoice()) {
            throw SettlementErrors.purchaseInvoiceInvalid("id", "A supplier correction cannot be corrected");
        }
        targets.lockPurchaseInvoices(List.of(original));
        requireNumberFree(company, original.getCounterpartyId(), number, null);
        if (in.issueDate().isBefore(original.getIssueDate())) {
            throw SettlementErrors.purchaseInvoiceInvalid("issueDate", "A correction cannot be dated before the invoice "
                    + original.getNumber() + " (" + original.getIssueDate() + ")");
        }
        BigDecimal adjustments = adjusted(original.getAdjustments(), money.gross());
        PurchaseInvoice c = new PurchaseInvoice();
        c.setId(UUID.randomUUID());
        c.setCompanyId(company);
        c.setKind(PurchaseInvoice.CORRECTION);
        c.setCorrectsId(original.getId());
        c.setCounterpartyId(original.getCounterpartyId());
        c.setCounterpartyName(original.getCounterpartyName());
        c.setCounterpartyNip(original.getCounterpartyNip());
        c.setNumber(number);
        c.setIssueDate(in.issueDate());
        c.setNet(money.net());
        c.setVat(money.vat());
        c.setGross(money.gross());
        c.setReason(in.reason().trim());
        stampCreated(c);
        original.setAdjustments(adjustments);
        try {
            repository.saveAndFlush(c);
            repository.saveAndFlush(original);
        } catch (DataIntegrityViolationException e) {
            throw duplicateOr(e, number);
        }
        allocations.restoreBounds(original, "Korekta " + number + " faktury " + original.getNumber()
                + ": do zapłaty " + Amounts.str(original.payable()));
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("kind", c.getKind());
        d.put("correctsId", original.getId().toString());
        d.put("correctsNumber", original.getNumber());
        d.put("gross", c.getGross());
        d.put("reason", c.getReason());
        d.put("payable", original.payable());
        audit.record(company, FinanceAuditLog.PURCHASE_INVOICE_REGISTERED, FinanceAuditLog.PURCHASE_INVOICE, c.getId(),
                c.getNumber(), d);
        return views.view(original);
    }

    // ------------------------------------------------------------------------------------------ cancel

    /**
     * Cancels a registration error (decision 13). An invoice releases its live allocations (origin
     * {@code INVOICE_CANCELLED}) and cancels its live corrections in the same transaction, each audited; a correction
     * alone is cancelled by giving its gross back from the original's {@code adjustments} (bound rule re-applied).
     */
    @Transactional
    public PurchaseInvoiceView cancel(UUID id, ReasonInput in) {
        String reason = SettlementAmounts.reason(in == null ? null : in.reason());
        UUID company = TenantContext.requireCompanyId();
        lock.lock(company);
        PurchaseInvoice p = repository.findByIdAndCompanyId(id, company)
                .orElseThrow(() -> new NotFoundException("Supplier invoice " + id));
        requireRegistered(p);
        if (p.isInvoice()) {
            allocations.releaseAllOnPurchaseInvoice(p, AllocationOrigin.INVOICE_CANCELLED, reason);
            for (PurchaseInvoice c : repository.findLiveCorrectionsOf(p.getId())) {
                markCancelled(c, reason);
            }
            p.setAdjustments(Amounts.ZERO); // every correction is gone: no intermediate sum can overflow
            markCancelled(p, reason);
            em.flush();
            return views.view(p);
        }
        PurchaseInvoice original = repository.findByIdAndCompanyId(p.getCorrectsId(), company).orElseThrow();
        targets.lockPurchaseInvoices(List.of(original));
        original.setAdjustments(adjusted(original.getAdjustments(), p.getGross().negate()));
        markCancelled(p, reason);
        em.flush();
        allocations.restoreBounds(original, "Anulowanie korekty " + p.getNumber() + " faktury " + original.getNumber()
                + ": do zapłaty " + Amounts.str(original.payable()));
        return views.view(original);
    }

    /** {@code current + delta}, 422 when its size would not fit {@code NUMERIC(15,2)} (a sum of corrections can grow). */
    private static BigDecimal adjusted(BigDecimal current, BigDecimal delta) {
        BigDecimal sum = Amounts.scale(current.add(delta));
        if (sum.abs().compareTo(ADJUSTMENTS_MAX) > 0) {
            throw SettlementErrors.purchaseInvoiceInvalid("gross", "The corrections of one invoice add up to too much");
        }
        return sum;
    }

    private void markCancelled(PurchaseInvoice p, String reason) {
        p.setStatus(PurchaseInvoice.CANCELLED);
        p.setCancelReason(reason);
        p.setCancelledAt(clock.instant());
        TenantContext.current().ifPresent(u -> {
            p.setCancelledBy(u.userId());
            p.setCancelledByEmail(email(u));
        });
        repository.save(p);
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("kind", p.getKind());
        d.put("reason", reason);
        d.put("gross", p.getGross());
        audit.record(p.getCompanyId(), FinanceAuditLog.PURCHASE_INVOICE_CANCELLED, FinanceAuditLog.PURCHASE_INVOICE,
                p.getId(), p.getNumber(), d);
    }

    // ------------------------------------------------------------------------------------------ read

    @Transactional(readOnly = true)
    public PurchaseInvoiceView get(UUID id) {
        return views.view(repository.findByIdAndCompanyId(id, TenantContext.requireCompanyId())
                .orElseThrow(() -> new NotFoundException("Supplier invoice " + id)));
    }

    /**
     * Invoices of the company, newest issue date first (corrections are shown inside their invoice).
     * {@code paymentStatus} is an enum name (400 otherwise); {@code overdue = true} keeps registered invoices with
     * something open and a due date before today; {@code from}/{@code to} bound the issue date; {@code q} matches the
     * number, supplier, KSeF number and order number.
     */
    @Transactional(readOnly = true)
    public PageResponse<PurchaseInvoiceSummary> list(UUID counterpartyId, String paymentStatus, Boolean overdue,
                                                     LocalDate from, LocalDate to, String q, Pageable p) {
        UUID company = TenantContext.requireCompanyId();
        StringBuilder jpql = new StringBuilder(" from PurchaseInvoice p where p.companyId = :company and p.kind = 'INVOICE'");
        Map<String, Object> params = new HashMap<>();
        params.put("company", company);
        if (from != null && to != null && from.isAfter(to)) {
            throw new BadRequestException("from must not be after to");
        }
        if (counterpartyId != null) {
            jpql.append(" and p.counterpartyId = :counterparty");
            params.put("counterparty", counterpartyId);
        }
        if (paymentStatus != null && !paymentStatus.isBlank()) {
            jpql.append(statusCondition(paymentStatus.trim()));
        }
        if (Boolean.TRUE.equals(overdue)) {
            jpql.append(" and p.status = 'REGISTERED' and p.gross + p.adjustments - p.settled > 0 and p.dueDate < :today");
            params.put("today", views.today());
        }
        if (from != null) {
            jpql.append(" and p.issueDate >= :from");
            params.put("from", from);
        }
        if (to != null) {
            jpql.append(" and p.issueDate <= :to");
            params.put("to", to);
        }
        if (q != null && !q.isBlank()) {
            String text = q.trim().toLowerCase(Locale.ROOT);
            if (text.length() > Q_MAX) {
                throw new BadRequestException("q must be at most " + Q_MAX + " characters");
            }
            jpql.append(" and (lower(p.number) like :q escape '!' or lower(p.counterpartyName) like :q escape '!'"
                    + " or lower(coalesce(p.ksefNumber, '')) like :q escape '!'"
                    + " or lower(coalesce(p.purchaseOrderNumber, '')) like :q escape '!')");
            params.put("q", "%" + text.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%");
        }
        TypedQuery<Long> count = em.createQuery("select count(p)" + jpql, Long.class);
        params.forEach(count::setParameter);
        long total = count.getSingleResult();
        TypedQuery<PurchaseInvoice> page = em.createQuery("select p" + jpql
                + " order by p.issueDate desc, p.createdAt desc, p.id desc", PurchaseInvoice.class);
        params.forEach(page::setParameter);
        page.setFirstResult((int) p.getOffset()).setMaxResults(p.getPageSize());
        return PageResponse.of(views.summaries(new ArrayList<>(page.getResultList())), p.getPageNumber(),
                p.getPageSize(), total);
    }

    /** The §5.2 status as a JPQL condition ({@code open = gross + adjustments - settled}). */
    private static String statusCondition(String status) {
        String open = "(p.gross + p.adjustments - p.settled)";
        String payable = "(p.gross + p.adjustments)";
        return switch (status) {
            case "NOT_APPLICABLE" -> " and p.status = 'CANCELLED'";
            case "PAID" -> " and p.status = 'REGISTERED' and " + open + " = 0";
            case "UNPAID" -> " and p.status = 'REGISTERED' and " + open + " <> 0 and " + payable
                    + " > 0 and p.settled = 0";
            case "PARTIALLY_PAID" -> " and p.status = 'REGISTERED' and " + open + " <> 0 and ((" + payable
                    + " > 0 and p.settled <> 0) or (" + payable + " <= 0 and " + open + " > 0))";
            case "TO_REFUND" -> " and p.status = 'REGISTERED' and " + payable + " <= 0 and " + open + " < 0";
            default -> throw new BadRequestException("paymentStatus must be one of NOT_APPLICABLE, UNPAID,"
                    + " PARTIALLY_PAID, PAID, TO_REFUND");
        };
    }

    // ------------------------------------------------------------------------------------------ helpers

    /** Field rules (422, naming the fields) after the amounts' format (400). */
    private Money validated(PurchaseInvoiceInput in) {
        List<FieldViolation> violations = PurchaseInvoiceRules.check(in, today());
        if (!violations.isEmpty()) {
            throw SettlementErrors.purchaseInvoiceInvalid(violations);
        }
        return PurchaseInvoiceRules.money(in.net(), in.vat(), in.gross());
    }

    /** Inventory's supplier (fresh) or the last snapshot when inventory is down; an archived supplier is allowed. */
    private CounterpartySnapshot supplier(UUID company, UUID counterpartyId) {
        CounterpartyRef ref = counterparties.resolve(company, counterpartyId).orElseThrow(() ->
                SettlementErrors.purchaseInvoiceInvalid("counterpartyId", "Counterparty " + counterpartyId
                        + " is unknown"));
        if (!ref.snapshot().isSupplier()) {
            throw SettlementErrors.purchaseInvoiceInvalid("counterpartyId", ref.snapshot().getName()
                    + " is not marked as a supplier");
        }
        return ref.snapshot();
    }

    /** The purchase order of {@code supplierId}, empty when none is given; unknown or another supplier's → 422. */
    private Optional<PurchaseOrderData> order(UUID company, UUID orderId, UUID supplierId) {
        if (orderId == null) {
            return Optional.empty();
        }
        PurchaseOrderData order = inventory.purchaseOrder(company, orderId).orElseThrow(() ->
                SettlementErrors.purchaseInvoiceInvalid("purchaseOrderId", "Purchase order " + orderId + " is unknown"));
        if (!supplierId.equals(order.counterpartyId())) {
            throw SettlementErrors.purchaseInvoiceInvalid("purchaseOrderId", "Purchase order " + order.number()
                    + " belongs to another supplier");
        }
        return Optional.of(order);
    }

    private void requireNumberFree(UUID company, UUID supplierId, String number, UUID self) {
        if (repository.numberTaken(company, supplierId, number, self)) {
            throw SettlementErrors.purchaseInvoiceDuplicate(number);
        }
    }

    private static RuntimeException duplicateOr(DataIntegrityViolationException e, String number) {
        if (String.valueOf(e.getMessage()).contains("uq_pi_number")) {
            return SettlementErrors.purchaseInvoiceDuplicate(number); // second line behind the check under the lock
        }
        return e;
    }

    private static void requireRegistered(PurchaseInvoice p) {
        if (!p.isRegistered()) {
            throw SettlementErrors.purchaseInvoiceNotRegistered(p.getNumber());
        }
    }

    /** Copies the editable fields; {@code order} replaces the stored order only when present. */
    private static void apply(PurchaseInvoice p, PurchaseInvoiceInput in, Money m, LocalDate due,
                              Optional<PurchaseOrderData> order) {
        p.setKsefNumber(blankToNull(in.ksefNumber()));
        p.setIssueDate(in.issueDate());
        p.setReceivedDate(in.receivedDate());
        p.setDueDate(due);
        p.setNet(m.net());
        p.setVat(m.vat());
        p.setGross(m.gross());
        p.setSplitPayment(Boolean.TRUE.equals(in.splitPayment()));
        if (in.purchaseOrderId() == null) {
            p.setPurchaseOrderId(null);
            p.setPurchaseOrderNumber(null);
        } else if (order.isPresent()) {
            p.setPurchaseOrderId(order.get().id());
            p.setPurchaseOrderNumber(order.get().number());
        }
        p.setNote(blankToNull(in.note()));
    }

    private void stampCreated(PurchaseInvoice p) {
        p.setCreatedAt(clock.instant());
        TenantContext.current().ifPresent(u -> {
            p.setCreatedBy(u.userId());
            p.setCreatedByEmail(email(u));
        });
    }

    private LocalDate today() {
        return views.today();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String email(CurrentUser u) {
        return u.email() != null && !u.email().isBlank() ? u.email() : String.valueOf(u.userId());
    }
}
