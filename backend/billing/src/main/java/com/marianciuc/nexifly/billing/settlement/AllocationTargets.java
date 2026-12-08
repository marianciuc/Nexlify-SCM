package com.marianciuc.nexifly.billing.settlement;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceLockPort;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceSettlementState;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoice;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Loads, checks and locks the targets of allocation rows (spec §5.7.1, §5.12). The caller holds the company lock (it,
 * not the order below, keeps several invoice locks deadlock-free); invoice locks ({@link InvoiceLockPort#lockFor}) are taken in {@link #LOCK_ORDER}, then each invoice is re-read
 * ({@code flush} + {@code refresh}, so nothing pending of this transaction is lost) before it is checked.
 */
@Component
@RequiredArgsConstructor
public class AllocationTargets {

    /** One requested row: {@code amount} is positive and of scale 2 (validated as text). */
    public record AllocationRequest(AllocationTargetType type, UUID targetId, BigDecimal amount) {
    }

    /** The checked and locked targets of a request, by id. */
    public record LockedTargets(Map<UUID, Invoice> invoices, Map<UUID, PaymentEntry> payments,
                                Map<UUID, PurchaseInvoice> purchases) {

        public static final LockedTargets NONE = new LockedTargets(Map.of(), Map.of(), Map.of());

        public LockedTargets(Map<UUID, Invoice> invoices, Map<UUID, PaymentEntry> payments) {
            this(invoices, payments, Map.of());
        }

        /** Payables of the target invoices, sales and supplier (the cash limit counts the transaction, spec §5.7.4). */
        public List<BigDecimal> payables() {
            return java.util.stream.Stream.concat(invoices.values().stream().map(InvoiceSettlementState::payable),
                    purchases.values().stream().map(PurchaseInvoice::payable)).toList();
        }

        /** Whether any target invoice is marked MPP. */
        public boolean anySplitPayment() {
            return invoices.values().stream().anyMatch(Invoice::isSplitPayment)
                    || purchases.values().stream().anyMatch(PurchaseInvoice::isSplitPayment);
        }
    }

    /**
     * The order in which settlement paths take invoice locks: ascending invoice id in its canonical text form. It only
     * keeps the sequence stable; it is <b>not</b> the order of the advisory keys underneath ({@code OrderLock} keys on
     * the sales order, or on the original invoice), so it does not by itself prevent deadlocks. Deadlock freedom rests
     * on the company lock ({@link SettlementLock}): every path that takes more than one invoice lock holds it first, so
     * at most one such path is in the section, and the KSeF job takes a single {@code OrderLock} only.
     */
    public static final Comparator<Invoice> LOCK_ORDER = Comparator.comparing(i -> i.getId().toString());

    private final InvoiceRepository invoices;
    private final PaymentEntryRepository entries;
    private final InvoiceLockPort invoiceLocks;
    private final PurchaseInvoiceRepository purchaseInvoices;
    private final EntityManager em;

    /** The targets of {@code rows} for payment {@code p} (see {@link #lock(UUID, UUID, PaymentDirection, UUID, List)}). */
    @Transactional(propagation = Propagation.MANDATORY)
    public LockedTargets lock(PaymentEntry p, List<AllocationRequest> rows) {
        return lock(p.getCompanyId(), p.getCounterpartyId(), p.getDirection(), p.getId(), rows);
    }

    /**
     * Loads every target of {@code rows} and checks it, 422 {@code ALLOCATION_TARGET_INVALID} otherwise: a sales
     * invoice of {@code company} whose buyer is {@code counterpartyId}, kind {@code DIRECT}/{@code ADVANCE}, not
     * {@code CANCELLED}; a payment that is posted, of the company and counterparty, of the opposite direction and not
     * {@code self}. Used before the payment exists (at
     * registration, {@code self = null}) and for an existing one.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public LockedTargets lock(UUID company, UUID counterpartyId, PaymentDirection direction, UUID self,
                              List<AllocationRequest> rows) {
        if (rows.isEmpty()) {
            return LockedTargets.NONE;
        }
        List<UUID> purchaseIds = ids(rows, AllocationTargetType.PURCHASE_INVOICE);
        List<UUID> invoiceIds = ids(rows, AllocationTargetType.SALES_INVOICE);
        List<UUID> paymentIds = ids(rows, AllocationTargetType.PAYMENT);

        Map<UUID, Invoice> byId = invoiceIds.isEmpty() ? Map.of()
                : invoices.findAllById(invoiceIds).stream().collect(Collectors.toMap(Invoice::getId, Function.identity()));
        for (UUID id : invoiceIds) {
            Invoice inv = byId.get(id);
            if (inv == null || !company.equals(inv.getIssuerCompanyId())) {
                throw SettlementErrors.allocationTargetInvalid("Invoice " + id + " is not an invoice of the company");
            }
        }
        Map<UUID, PurchaseInvoice> purchaseById = purchaseIds.isEmpty() ? Map.of()
                : purchaseInvoices.findAllById(purchaseIds).stream()
                        .collect(Collectors.toMap(PurchaseInvoice::getId, Function.identity()));
        for (UUID id : purchaseIds) {
            PurchaseInvoice pi = purchaseById.get(id);
            if (pi == null || !company.equals(pi.getCompanyId())) {
                throw SettlementErrors.allocationTargetInvalid("Supplier invoice " + id
                        + " is not a supplier invoice of the company");
            }
        }
        lockInvoices(byId.values());
        lockPurchaseInvoices(purchaseById.values());
        Map<UUID, Invoice> locked = new LinkedHashMap<>();
        for (UUID id : invoiceIds) {
            Invoice inv = byId.get(id);
            check(inv, counterpartyId);
            locked.put(id, inv);
        }
        Map<UUID, PurchaseInvoice> lockedPurchases = new LinkedHashMap<>();
        for (UUID id : purchaseIds) {
            PurchaseInvoice pi = purchaseById.get(id);
            check(pi, counterpartyId);
            lockedPurchases.put(id, pi);
        }

        Map<UUID, PaymentEntry> payments = new LinkedHashMap<>();
        for (UUID id : paymentIds) {
            PaymentEntry q = entries.findById(id).filter(x -> company.equals(x.getCompanyId())).orElseThrow(() ->
                    SettlementErrors.allocationTargetInvalid("Payment " + id + " is not a payment of the company"));
            check(q, counterpartyId, direction, self);
            payments.put(id, q);
        }
        return new LockedTargets(locked, payments, lockedPurchases);
    }

    /**
     * Takes the invoice locks of {@code targets} in {@link #LOCK_ORDER} and re-reads each invoice. The caller must hold
     * the company lock: it, not the order, guarantees no deadlock between two multi-invoice lockers. Pending changes of this transaction are flushed first, so the re-read loses nothing.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockInvoices(Collection<Invoice> targets) {
        List<Invoice> ordered = targets.stream().filter(Objects::nonNull).distinct().sorted(LOCK_ORDER).toList();
        for (Invoice inv : ordered) {
            invoiceLocks.lockFor(inv);
        }
        if (!ordered.isEmpty()) {
            em.flush();
            ordered.forEach(em::refresh);
        }
    }

    /**
     * Row-locks (SELECT ... FOR UPDATE through {@code refresh}) and re-reads supplier invoices in ascending id order,
     * flushing pending changes first. They have no advisory lock of their own: the company lock the caller holds
     * serialises every writer, the row lock and {@code @Version} are the second line.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockPurchaseInvoices(Collection<PurchaseInvoice> targets) {
        List<PurchaseInvoice> ordered = targets.stream().filter(Objects::nonNull).distinct()
                .sorted(Comparator.comparing(i -> i.getId().toString())).toList();
        if (ordered.isEmpty()) {
            return;
        }
        em.flush();
        ordered.forEach(i -> em.refresh(i, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE));
    }

    private static List<UUID> ids(List<AllocationRequest> rows, AllocationTargetType type) {
        return rows.stream().filter(r -> r.type() == type).map(AllocationRequest::targetId).distinct().toList();
    }

    private static void check(Invoice inv, UUID counterpartyId) {
        if (inv.getKind() != InvoiceKind.DIRECT && inv.getKind() != InvoiceKind.ADVANCE) {
            throw SettlementErrors.allocationTargetInvalid("Invoice " + inv.getNumber()
                    + " is not a VAT, settlement or advance invoice (" + inv.getKind() + ")");
        }
        if (inv.getStatus() == InvoiceStatus.CANCELLED) {
            throw SettlementErrors.allocationTargetInvalid("Invoice " + inv.getNumber() + " is cancelled");
        }
        if (counterpartyId == null || !counterpartyId.equals(inv.getBuyerCounterpartyId())) {
            throw SettlementErrors.allocationTargetInvalid("Invoice " + inv.getNumber()
                    + " belongs to another counterparty");
        }
    }

    private static void check(PurchaseInvoice pi, UUID counterpartyId) {
        if (!pi.isInvoice()) {
            throw SettlementErrors.allocationTargetInvalid("Document " + pi.getNumber()
                    + " is a supplier correction, not an invoice");
        }
        if (!pi.isRegistered()) {
            throw SettlementErrors.allocationTargetInvalid("Supplier invoice " + pi.getNumber() + " is cancelled");
        }
        if (counterpartyId == null || !counterpartyId.equals(pi.getCounterpartyId())) {
            throw SettlementErrors.allocationTargetInvalid("Supplier invoice " + pi.getNumber()
                    + " belongs to another counterparty");
        }
    }

    private static void check(PaymentEntry q, UUID counterpartyId, PaymentDirection direction, UUID self) {
        if (q.getId().equals(self)) {
            throw SettlementErrors.allocationTargetInvalid("A payment cannot be allocated to itself");
        }
        if (q.getStatus() != EntryStatus.POSTED) {
            throw SettlementErrors.allocationTargetInvalid("Payment " + q.getNumber() + " is cancelled");
        }
        if (q.getPurpose() != PaymentPurpose.COUNTERPARTY || counterpartyId == null
                || !counterpartyId.equals(q.getCounterpartyId())) {
            throw SettlementErrors.allocationTargetInvalid("Payment " + q.getNumber()
                    + " belongs to another counterparty");
        }
        if (q.getDirection() == direction) {
            throw SettlementErrors.allocationTargetInvalid("Payment " + q.getNumber()
                    + " has the same direction; only a counter-payment can be a target");
        }
    }
}
