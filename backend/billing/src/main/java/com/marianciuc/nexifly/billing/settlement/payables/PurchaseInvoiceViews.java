package com.marianciuc.nexifly.billing.settlement.payables;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.invoice.InvoiceSettlementState;
import com.marianciuc.nexifly.billing.settlement.PaymentAllocation;
import com.marianciuc.nexifly.billing.settlement.PaymentAllocationRepository;
import com.marianciuc.nexifly.billing.settlement.PaymentViews;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.AllocationView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PartyRef;
import com.marianciuc.nexifly.billing.settlement.SettlementRoles;
import com.marianciuc.nexifly.billing.settlement.AllocationStatus;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceDtos.OrderRef;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceDtos.PurchaseActions;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceDtos.PurchaseCorrectionRef;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceDtos.PurchaseInvoiceSummary;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceDtos.PurchaseInvoiceView;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Views of supplier invoices. A caller without any {@link SettlementRoles#READ_ROLES} role (the purchaser) sees the
 * invoice and its amounts but no allocation (hence no payment) and cannot pay it. A list is built from its rows alone.
 */
@Component
@RequiredArgsConstructor
public class PurchaseInvoiceViews {

    private final PurchaseInvoiceRepository repository;
    private final PaymentAllocationRepository allocations;
    private final PaymentViews paymentViews;
    private final Clock clock;

    public LocalDate today() {
        return LocalDate.now(clock.withZone(NexlifyTime.ZONE));
    }

    /** Whether the row is a live settlement item: a registered invoice (never a correction or a cancelled one). */
    static boolean isItem(PurchaseInvoice p) {
        return p.isInvoice() && p.isRegistered();
    }

    /** The §5.2 status of the row ({@code NOT_APPLICABLE} for a non-item). */
    static String paymentStatus(PurchaseInvoice p) {
        return InvoiceSettlementState.status(isItem(p), p.payable(), Amounts.scale(p.getSettled())).name();
    }

    /** {@code null} for a non-item; 0 when nothing is open or not yet due; else today − due. */
    static Integer daysOverdue(PurchaseInvoice p, LocalDate today) {
        if (!isItem(p)) {
            return null;
        }
        return p.open().signum() <= 0 || p.getDueDate() == null ? 0
                : InvoiceSettlementState.overdueDays(p.getDueDate(), today);
    }

    public PurchaseInvoiceView view(PurchaseInvoice p) {
        Set<String> roles = TenantContext.current().map(CurrentUser::roles).orElse(Set.of());
        boolean read = roles.stream().anyMatch(SettlementRoles.READ_ROLES::contains);
        boolean operate = roles.stream().anyMatch(SettlementRoles.OPERATE_ROLES::contains);
        boolean payables = roles.stream().anyMatch(SettlementRoles.PAYABLES_ROLES::contains);
        boolean item = isItem(p);
        List<PaymentAllocation> rows = p.isInvoice() ? allocations.findOnPurchaseInvoice(p.getId()) : List.of();
        boolean anyLive = rows.stream().anyMatch(a -> a.getStatus() == AllocationStatus.LIVE);
        List<AllocationView> shown = read ? paymentViews.allocationViews(rows) : List.of();
        List<PurchaseCorrectionRef> corrections = p.isInvoice()
                ? repository.findCorrectionsOf(List.of(p.getId())).stream().map(PurchaseInvoiceViews::ref).toList()
                : List.of();
        BigDecimal open = item ? p.open() : Amounts.ZERO;
        PurchaseActions actions = new PurchaseActions(item && payables, item && payables && !anyLive,
                item && payables, p.isRegistered() && payables, item && operate && open.signum() > 0, item && operate && open.signum() < 0);
        boolean invoice = p.isInvoice();
        return new PurchaseInvoiceView(p.getId().toString(), p.getKind(), p.getStatus(), p.getNumber(),
                p.getKsefNumber(), new PartyRef(p.getCounterpartyId().toString(), p.getCounterpartyName(),
                p.getCounterpartyNip()), str(p.getIssueDate()), str(p.getReceivedDate()), str(p.getDueDate()),
                Amounts.str(p.getNet()), Amounts.str(p.getVat()), Amounts.str(p.getGross()),
                Amounts.str(p.getAdjustments()), Amounts.str(invoice ? p.payable() : Amounts.ZERO),
                Amounts.str(p.getSettled()), Amounts.str(open), paymentStatus(p), daysOverdue(p, today()),
                p.isSplitPayment(), p.getPurchaseOrderId() == null ? null
                : new OrderRef(p.getPurchaseOrderId().toString(), p.getPurchaseOrderNumber()), p.getNote(), corrections,
                shown, str(p.getCreatedAt()), p.getCreatedByEmail(), str(p.getCancelledAt()), p.getCancelReason(),
                actions);
    }

    public List<PurchaseInvoiceSummary> summaries(List<PurchaseInvoice> rows) {
        LocalDate today = today();
        return rows.stream().map(p -> new PurchaseInvoiceSummary(p.getId().toString(), p.getKind(), p.getStatus(),
                p.getNumber(), p.getCounterpartyId().toString(), p.getCounterpartyName(), str(p.getIssueDate()),
                str(p.getDueDate()), Amounts.str(p.getGross()), Amounts.str(p.isInvoice() ? p.payable() : Amounts.ZERO),
                Amounts.str(isItem(p) ? p.open() : Amounts.ZERO), paymentStatus(p), daysOverdue(p, today),
                p.getPurchaseOrderNumber())).toList();
    }

    private static PurchaseCorrectionRef ref(PurchaseInvoice c) {
        return new PurchaseCorrectionRef(c.getId().toString(), c.getNumber(), str(c.getIssueDate()),
                Amounts.str(c.getGross()), c.getReason(), c.getStatus());
    }

    private static String str(LocalDate d) {
        return d == null ? null : d.toString();
    }

    private static String str(Instant at) {
        return at == null ? null : at.toString();
    }
}
