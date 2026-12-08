package com.marianciuc.nexifly.billing.settlement;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.AllocationActions;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.AllocationView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.DocRef;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PartyRef;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PaymentActions;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PaymentSummary;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PaymentView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.RegisterRef;
import com.marianciuc.nexifly.billing.settlement.cash.CashBook;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoice;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceRepository;
import com.marianciuc.nexifly.billing.settlement.cash.CashRegister;
import com.marianciuc.nexifly.billing.settlement.cash.CashRegisterRepository;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Views of journal entries and allocations. A list is built from its rows plus batch queries (registers; payments and
 * invoices of allocations), never one query per row.
 */
@Component
@RequiredArgsConstructor
public class PaymentViews {

    private final PaymentEntryRepository entries;
    private final CashRegisterRepository registers;
    private final CashBook book;
    private final PaymentAllocationRepository allocations;
    private final InvoiceRepository invoices;
    private final PurchaseInvoiceRepository purchaseInvoices;

    /** {@code KP}/{@code KW} for a cash document, else {@code null}. */
    public static String docType(PaymentEntry e) {
        if (e.getMethod() != PaymentMethod.CASH) {
            return null;
        }
        return e.getDirection() == PaymentDirection.IN ? "KP" : "KW";
    }

    /** The acknowledged warnings stored with the entry ({@code "CASH_LIMIT,SPLIT_PAYMENT"}). */
    public static List<String> warnings(PaymentEntry e) {
        String w = e.getAcknowledgedWarnings();
        return w == null || w.isBlank() ? List.of() : Arrays.stream(w.split(",")).map(String::trim).toList();
    }

    /**
     * What is still free to allocate: only a posted counterparty payment can ever be allocated, so a cancelled entry
     * and an OTHER / bank deposit / bank withdrawal entry have nothing.
     */
    public static BigDecimal unallocated(PaymentEntry e) {
        return e.getStatus() == EntryStatus.POSTED && e.getPurpose() == PaymentPurpose.COUNTERPARTY ? e.unallocated()
                : Amounts.ZERO;
    }

    /** Registers of {@code rows} by id, one query (none when no row is a cash document). */
    public Map<UUID, CashRegister> registersOf(Collection<PaymentEntry> rows) {
        Set<UUID> ids = rows.stream().map(PaymentEntry::getRegisterId).filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());
        return ids.isEmpty() ? Map.of()
                : registers.findAllById(ids).stream().collect(Collectors.toMap(CashRegister::getId, Function.identity()));
    }

    public List<PaymentSummary> summaries(List<PaymentEntry> rows) {
        Map<UUID, CashRegister> regs = registersOf(rows);
        // storno markers in two batch queries at most (never one per row)
        Set<UUID> reversesIds = rows.stream().map(PaymentEntry::getReversesEntryId).filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());
        Map<UUID, String> reversesNumbers = new java.util.HashMap<>();
        if (!reversesIds.isEmpty()) {
            entries.findAllById(reversesIds).forEach(x -> reversesNumbers.put(x.getId(), x.getNumber()));
        }
        Set<UUID> cashPosted = rows.stream().filter(e -> e.getMethod() == PaymentMethod.CASH
                && e.getStatus() == EntryStatus.POSTED).map(PaymentEntry::getId).collect(Collectors.toSet());
        Map<UUID, String> reversedByNumbers = new java.util.HashMap<>();
        if (!cashPosted.isEmpty()) {
            entries.findByReversesEntryIdInAndStatus(cashPosted, EntryStatus.POSTED)
                    .forEach(x -> reversedByNumbers.put(x.getReversesEntryId(), x.getNumber()));
        }
        return rows.stream().map(e -> {
            CashRegister r = e.getRegisterId() == null ? null : regs.get(e.getRegisterId());
            return new PaymentSummary(e.getId().toString(), e.getNumber(), e.getDirection().name(), e.getMethod().name(),
                    docType(e), e.getStatus().name(), Amounts.str(e.getAmount()), Amounts.str(unallocated(e)),
                    e.getPaymentDate().toString(), r == null ? null : r.getCode(),
                    e.getCounterpartyId() == null ? null : e.getCounterpartyId().toString(), e.getCounterpartyName(),
                    e.getPartyName(), e.getDescription(), warnings(e), e.getCreatedByEmail(),
                    e.getReversesEntryId() == null ? null : reversesNumbers.get(e.getReversesEntryId()),
                    reversedByNumbers.get(e.getId()));
        }).toList();
    }

    public PaymentView view(PaymentEntry e) {
        CashRegister r = e.getRegisterId() == null ? null : registers.findById(e.getRegisterId()).orElse(null);
        DocRef reverses = e.getReversesEntryId() == null ? null
                : entries.findById(e.getReversesEntryId()).map(x -> new DocRef(x.getId().toString(), x.getNumber()))
                        .orElse(null);
        DocRef reversedBy = entries.findFirstByReversesEntryIdAndStatus(e.getId(), EntryStatus.POSTED)
                .map(x -> new DocRef(x.getId().toString(), x.getNumber())).orElse(null);
        Set<String> roles = TenantContext.current().map(CurrentUser::roles).orElse(Set.of());
        boolean read = roles.stream().anyMatch(SettlementRoles.READ_ROLES::contains);
        boolean operate = roles.stream().anyMatch(SettlementRoles.OPERATE_ROLES::contains);
        boolean manage = roles.stream().anyMatch(SettlementRoles.MANAGE_ROLES::contains);
        boolean posted = e.getStatus() == EntryStatus.POSTED;
        boolean cash = e.getMethod() == PaymentMethod.CASH;
        boolean inClosedPeriod = cash && r != null && e.getPaymentDate().isBefore(book.openFrom(r));
        PaymentActions actions = new PaymentActions(
                posted && operate && !inClosedPeriod && reversedBy == null
                        && (e.getReversesEntryId() == null || manage), // a storno is undone only by MANAGE
                posted && manage && inClosedPeriod && e.getReversesEntryId() == null && reversedBy == null
                        && CashRegister.ACTIVE.equals(r.getStatus()),
                posted && operate && e.getPurpose() == PaymentPurpose.COUNTERPARTY && e.unallocated().signum() > 0,
                cash && read);
        return new PaymentView(e.getId().toString(), e.getNumber(), e.getDirection().name(), e.getMethod().name(),
                e.getPurpose().name(), docType(e), e.getStatus().name(), Amounts.str(e.getAmount()),
                Amounts.str(e.getAllocatedAmount()), Amounts.str(unallocated(e)), e.getPaymentDate().toString(),
                r == null ? null : new RegisterRef(r.getId().toString(), r.getCode(), r.getName()),
                e.getCounterpartyId() == null ? null
                        : new PartyRef(e.getCounterpartyId().toString(), e.getCounterpartyName(), e.getCounterpartyNip()),
                e.getPartyName(), e.getDescription(), e.getBankReference(), e.isSplitPayment(), warnings(e), reverses,
                reversedBy, str(e.getCreatedAt()), e.getCreatedByEmail(), str(e.getCancelledAt()),
                e.getCancelledByEmail(), e.getCancelReason(),
                allocationViews(allocations.findTouchingPayment(e.getId()), Map.of(e.getId(), e)), actions);
    }

    /** Views of {@code rows} in their order (live and released); two batch queries at most, none when empty. */
    public List<AllocationView> allocationViews(List<PaymentAllocation> rows) {
        return allocationViews(rows, Map.of());
    }

    private List<AllocationView> allocationViews(List<PaymentAllocation> rows, Map<UUID, PaymentEntry> known) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Set<UUID> paymentIds = new java.util.HashSet<>();
        Set<UUID> invoiceIds = new java.util.HashSet<>();
        Set<UUID> purchaseIds = new java.util.HashSet<>();
        for (PaymentAllocation a : rows) {
            paymentIds.add(a.getPaymentId());
            if (a.getTargetPaymentId() != null) {
                paymentIds.add(a.getTargetPaymentId());
            }
            if (a.getInvoiceId() != null) {
                invoiceIds.add(a.getInvoiceId());
            }
            if (a.getPurchaseInvoiceId() != null) {
                purchaseIds.add(a.getPurchaseInvoiceId());
            }
        }
        Map<UUID, PaymentEntry> payments = new java.util.HashMap<>(known);
        paymentIds.removeAll(known.keySet());
        if (!paymentIds.isEmpty()) {
            entries.findAllById(paymentIds).forEach(p -> payments.put(p.getId(), p));
        }
        Map<UUID, Invoice> invs = invoiceIds.isEmpty() ? Map.of()
                : invoices.findAllById(invoiceIds).stream().collect(Collectors.toMap(Invoice::getId, Function.identity()));
        Map<UUID, PurchaseInvoice> purchases = purchaseIds.isEmpty() ? Map.of()
                : purchaseInvoices.findAllById(purchaseIds).stream()
                        .collect(Collectors.toMap(PurchaseInvoice::getId, Function.identity()));
        boolean operate = TenantContext.current().map(CurrentUser::roles).orElse(Set.of()).stream()
                .anyMatch(SettlementRoles.OPERATE_ROLES::contains);
        return rows.stream().map(a -> {
            PaymentEntry p = payments.get(a.getPaymentId());
            UUID targetId = switch (a.getTargetType()) {
                case SALES_INVOICE -> a.getInvoiceId();
                case PURCHASE_INVOICE -> a.getPurchaseInvoiceId();
                case PAYMENT -> a.getTargetPaymentId();
            };
            String targetNumber = switch (a.getTargetType()) {
                case SALES_INVOICE -> invs.containsKey(a.getInvoiceId()) ? invs.get(a.getInvoiceId()).getNumber() : null;
                case PURCHASE_INVOICE -> purchases.containsKey(a.getPurchaseInvoiceId())
                        ? purchases.get(a.getPurchaseInvoiceId()).getNumber() : null;
                case PAYMENT -> payments.containsKey(a.getTargetPaymentId())
                        ? payments.get(a.getTargetPaymentId()).getNumber() : null;
            };
            boolean live = a.getStatus() == AllocationStatus.LIVE;
            return new AllocationView(a.getId().toString(), a.getPaymentId().toString(),
                    p == null ? null : p.getNumber(), p == null ? null : p.getPaymentDate().toString(),
                    p == null ? null : p.getMethod().name(), a.getTargetType().name(),
                    targetId == null ? null : targetId.toString(), targetNumber, Amounts.str(a.getAmount()),
                    a.getStatus().name(), a.getOrigin().name(), str(a.getCreatedAt()), a.getCreatedByEmail(),
                    str(a.getReleasedAt()), a.getReleasedByEmail(), a.getReleaseReason(),
                    new AllocationActions(live && operate && a.getOrigin() != AllocationOrigin.STORNO),
                    kindOf(a, invs, purchases), faKindOf(a, invs));
        }).toList();
    }

    /** Kind of the allocated document: the direct invoice kind, the supplier invoice kind; none for a payment. */
    private static String kindOf(PaymentAllocation a, Map<UUID, Invoice> invs, Map<UUID, PurchaseInvoice> purchases) {
        return switch (a.getTargetType()) {
            case SALES_INVOICE -> invs.containsKey(a.getInvoiceId()) ? invs.get(a.getInvoiceId()).getKind().name() : null;
            case PURCHASE_INVOICE -> purchases.containsKey(a.getPurchaseInvoiceId())
                    ? purchases.get(a.getPurchaseInvoiceId()).getKind() : null;
            case PAYMENT -> null;
        };
    }

    private static String faKindOf(PaymentAllocation a, Map<UUID, Invoice> invs) {
        return a.getTargetType() == AllocationTargetType.SALES_INVOICE && invs.containsKey(a.getInvoiceId())
                ? invs.get(a.getInvoiceId()).getFaKind() : null;
    }

    private static String str(Instant at) {
        return at == null ? null : at.toString();
    }
}
