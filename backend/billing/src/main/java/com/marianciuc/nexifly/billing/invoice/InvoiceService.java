package com.marianciuc.nexifly.billing.invoice;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.commission.CommissionCalculator;
import com.marianciuc.nexifly.billing.commission.CommissionService;
import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.company.CompanyData;
import com.marianciuc.nexifly.billing.company.CompanyDirectory;
import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.config.BillingProperties;
import com.marianciuc.nexifly.billing.messaging.BillingEventPublisher;
import com.marianciuc.nexifly.billing.messaging.Commands;
import com.marianciuc.nexifly.billing.payment.PaymentSessions;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Saga side of invoices: IssueInvoices, CancelInvoices, IssueCreditNote, transfer TRANSPORT invoice, overdue. */
@Slf4j
@Service
@RequiredArgsConstructor
public class InvoiceService {

    public static final String CREDIT_NOTE_EXCEEDS_INVOICE = "CREDIT_NOTE_EXCEEDS_INVOICE";
    private static final Duration DEFAULT_PAYMENT_WINDOW = Duration.ofHours(48);

    private final InvoiceRepository invoices;
    private final InvoiceFactory factory;
    private final InvoiceDocuments documents;
    private final CompanyDirectory companies;
    private final CommissionService commissions;
    private final PaymentSessions paymentSessions;
    private final BillingEventPublisher events;
    private final BillingProperties props;
    private final Clock clock;

    /**
     * GOODS (seller → buyer) + TRANSPORT (platform → buyer) for one order (vault 11 §4.1). Idempotent by
     * (orderId, kind): a repeated command re-publishes {@code InvoiceIssued} for the existing invoices so the saga
     * gets its reply.
     */
    @Transactional
    public List<Invoice> issueForOrder(Commands.IssueInvoices cmd) {
        if (cmd.orderId() == null || cmd.seller() == null || cmd.buyer() == null) {
            throw new BadRequestException("IssueInvoices needs orderId, seller, buyer");
        }
        List<Invoice> result = new ArrayList<>();
        Optional<Invoice> goodsExisting = invoices.findByOrderIdAndKind(cmd.orderId(), InvoiceKind.GOODS);
        Optional<Invoice> transportExisting = invoices.findByOrderIdAndKind(cmd.orderId(), InvoiceKind.TRANSPORT);
        boolean needTransport = cmd.expectsTransport() && Amounts.positive(cmd.deliveryPriceNet());
        if (cmd.expectsTransport() && !needTransport) {
            log.warn("IssueInvoices {} expects TRANSPORT but delivery.priceNet is 0 — no transport invoice", cmd.orderId());
        }
        if (goodsExisting.isPresent() && (transportExisting.isPresent() || !needTransport)) {
            goodsExisting.ifPresent(result::add);
            transportExisting.ifPresent(result::add);
            result.forEach(events::invoiceIssued);
            return result;
        }

        CompanyProfile seller = companies.resolve(cmd.seller());
        CompanyProfile buyer = companies.resolve(cmd.buyer());
        String orderNumber = cmd.orderNumber() != null ? cmd.orderNumber() : cmd.orderId().toString();
        Instant due = cmd.paymentDueAt() != null ? cmd.paymentDueAt() : clock.instant().plus(DEFAULT_PAYMENT_WINDOW);
        LocalDate saleDate = cmd.saleDate();

        if (goodsExisting.isEmpty()) {
            if (cmd.lines() == null || cmd.lines().isEmpty()) {
                throw new BadRequestException("IssueInvoices without lines");
            }
            LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
            List<InvoiceCalculator.LineInput> lines = new ArrayList<>();
            List<CommissionCalculator.Line> commissionLines = new ArrayList<>();
            for (Commands.Line l : cmd.lines()) {
                BigDecimal rate = l.commissionRatePct() != null ? l.commissionRatePct()
                        : cmd.commissionRatePct() != null ? cmd.commissionRatePct()
                        : commissions.rateFor(l.categoryId(), today);
                InvoiceCalculator.LineInput in = new InvoiceCalculator.LineInput(l.sku(),
                        l.name() != null ? l.name() : (l.sku() != null ? l.sku() : "Towar"),
                        l.quantity(), l.unit(), l.unitPriceNet(),
                        l.vatRate() != null ? l.vatRate() : BigDecimal.valueOf(23), l.categoryId(), rate);
                lines.add(in);
                commissionLines.add(new CommissionCalculator.Line(Amounts.scale(in.quantity().multiply(in.unitPriceNet())), rate));
            }
            Invoice goods = factory.create(new InvoiceFactory.Spec(InvoiceKind.GOODS, seller, buyer, seller.getName(),
                    cmd.orderId(), orderNumber, saleDate, due, lines));
            CommissionCalculator.Result c = CommissionCalculator.forOrder(commissionLines,
                    props.commission().defaultRatePct(), props.commission().minPerOrder());
            BigDecimal commission = cmd.commissionNet() != null ? Amounts.scale(cmd.commissionNet()) : c.commission();
            goods.setCommissionNet(commission);
            goods.setCommissionRate(CommissionCalculator.effectiveRate(commission, goods.getNet()));
            invoices.save(goods);
            documents.store(goods);
            result.add(goods);
            if (cmd.totalGross() != null && !needTransport && cmd.totalGross().compareTo(goods.getGross()) != 0) {
                log.warn("IssueInvoices {}: orders totalGross {} ≠ billing gross {} (billing's computation is used)",
                        cmd.orderId(), cmd.totalGross(), goods.getGross());
            }
        } else {
            result.add(goodsExisting.get());
        }

        if (needTransport) {
            if (transportExisting.isEmpty()) {
                CompanyProfile platform = companies.resolve(new CompanyData(props.platform().companyId(), null, null, null, null));
                BigDecimal rate = cmd.deliveryVatRate() != null ? cmd.deliveryVatRate() : props.platform().transportVatRate();
                String name = cmd.deliveryDescription() != null ? cmd.deliveryDescription()
                        : "Usługa transportowa — zamówienie " + orderNumber;
                Invoice transport = factory.create(new InvoiceFactory.Spec(InvoiceKind.TRANSPORT, platform, buyer,
                        seller.getName(), cmd.orderId(), orderNumber, saleDate, due,
                        List.of(new InvoiceCalculator.LineInput(null, name, BigDecimal.ONE, "usł.", cmd.deliveryPriceNet(), rate,
                                null, null))));
                invoices.save(transport);
                documents.store(transport);
                result.add(transport);
            } else {
                result.add(transportExisting.get());
            }
        }
        result.forEach(events::invoiceIssued);
        return result;
    }

    /**
     * CancelInvoices (vault 11 §3, §4.4a): open sessions are expired; an unpaid invoice → CANCELLED; a (partly)
     * paid one gets a correction over the whole remaining amount → CORRECTED (the command's handler then
     * refunds the money through {@code RefundService}). Each invoice answers with {@code InvoiceCancelled}.
     *
     * @return false when the order has no invoices, so there can be no money either
     */
    @Transactional
    public boolean cancelForOrder(UUID orderId, String reason) {
        paymentSessions.cancelOpenForOrder(orderId, "CANCELLED");
        List<Invoice> ofOrder = invoices.lockByOrderId(orderId);
        for (Invoice inv : ofOrder) {
            if (inv.getKind() != InvoiceKind.GOODS && inv.getKind() != InvoiceKind.TRANSPORT) {
                continue;
            }
            if (inv.getStatus().isOpen() || inv.getStatus() == InvoiceStatus.PAID) {
                if (inv.getPaid().signum() == 0) {
                    inv.setStatus(InvoiceStateMachine.transition(inv.getStatus(), InvoiceStatus.CANCELLED));
                    inv.setReason(reason);
                } else {
                    BigDecimal remaining = inv.getGross().subtract(inv.getCredited());
                    if (remaining.signum() > 0) {
                        issueCorrection(inv, remaining, ORDER_CANCELLED, null);
                    }
                    inv.setReason(reason);
                }
            }
            events.invoiceCancelled(inv);
        }
        return !ofOrder.isEmpty();
    }

    /**
     * IssueCreditNote (dispute decision / cancellation after payment). Idempotent by the natural key of
     * billing-commands.md: orderId + disputeId, or orderId + reason {@code ORDER_CANCELLED} — a resend (new eventId)
     * re-publishes {@code CreditNoteIssued} of the existing correction instead of crediting twice. A full-cancel
     * credit note after {@code CancelInvoices} already corrected the invoice is answered the same way.
     */
    @Transactional
    public List<Invoice> issueCreditNote(Commands.IssueCreditNote cmd) {
        InvoiceKind kind = cmd.invoiceKind() == null ? InvoiceKind.GOODS : InvoiceKind.valueOf(cmd.invoiceKind());
        if (ORDER_CANCELLED.equals(cmd.reason()) && cmd.disputeNumber() == null) {
            return correctOrderInFull(cmd.orderId(), kind, cmd.amountGross());
        }
        Invoice original = invoices.lockByOrderId(cmd.orderId()).stream()
                .filter(i -> i.getKind() == kind).findFirst()
                .orElseThrow(() -> new BadRequestException("No " + kind + " invoice for order " + cmd.orderId()));
        List<Invoice> previous = invoices.findByCorrectsInvoiceIdIn(List.of(original.getId()));
        Optional<Invoice> same = previous.stream().filter(c -> cmd.disputeNumber() != null
                        ? cmd.disputeNumber().equals(c.getDisputeNumber())
                        : cmd.reason() != null && cmd.reason().equals(c.getReason()))
                .findFirst();
        if (same.isEmpty() && ORDER_CANCELLED.equals(cmd.reason())
                && original.getCredited().compareTo(original.getGross()) >= 0) {
            same = previous.stream().max(java.util.Comparator.comparing(Invoice::getIssuedAt));
        }
        if (same.isPresent()) {
            events.creditNoteIssued(original, same.get());
            return List.of(same.get());
        }
        return List.of(issueCorrection(original, cmd.amountGross(), cmd.reason(), cmd.disputeNumber()));
    }

    /**
     * Full cancellation after payment (vault 11 §3, 41 F7; orders T17 sends {@code IssueCreditNote{ORDER_CANCELLED,
     * amountGross = order totalGross}} for the order, not per invoice). A paid VAT invoice is never deleted or
     * cancelled: every GOODS / TRANSPORT invoice with money on it gets a faktura korygująca (FK) over its remaining
     * gross → CORRECTED; an invoice nobody paid → CANCELLED (+ {@code InvoiceCancelled}). The money goes back through
     * the separate {@code RefundPayment}. A resend finds nothing left to correct and re-publishes the reply of the
     * commanded kind (natural key orderId + ORDER_CANCELLED).
     */
    private List<Invoice> correctOrderInFull(UUID orderId, InvoiceKind replyKind, BigDecimal orderGross) {
        paymentSessions.cancelOpenForOrder(orderId, "CANCELLED");
        List<Invoice> sales = invoices.lockByOrderId(orderId).stream()
                .filter(i -> i.getKind() == InvoiceKind.GOODS || i.getKind() == InvoiceKind.TRANSPORT).toList();
        if (sales.isEmpty()) {
            throw new BadRequestException("No invoices for order " + orderId);
        }
        BigDecimal invoiced = Amounts.scale(sales.stream().map(Invoice::getGross).reduce(BigDecimal.ZERO, BigDecimal::add));
        if (orderGross != null && Amounts.scale(orderGross).compareTo(invoiced) != 0) {
            log.warn("IssueCreditNote {} ORDER_CANCELLED: amountGross {} ≠ invoiced gross {} (each invoice is corrected "
                    + "over its own remaining amount)", orderId, orderGross, invoiced);
        }
        List<Invoice> issued = new ArrayList<>();
        for (Invoice inv : sales) {
            switch (cancelAction(inv)) {
                case CORRECT -> issued.add(issueCorrection(inv, inv.getGross().subtract(inv.getCredited()), ORDER_CANCELLED, null));
                case CANCEL -> {
                    inv.setStatus(InvoiceStateMachine.transition(inv.getStatus(), InvoiceStatus.CANCELLED));
                    inv.setReason(ORDER_CANCELLED);
                    events.invoiceCancelled(inv);
                }
                case NONE -> { }
            }
        }
        if (!issued.isEmpty()) {
            return issued;
        }
        List<Invoice> existing = new ArrayList<>();
        sales.stream().filter(i -> i.getKind() == replyKind).findFirst().ifPresent(original ->
                invoices.findByCorrectsInvoiceIdIn(List.of(original.getId())).stream()
                        .max(java.util.Comparator.comparing(Invoice::getIssuedAt))
                        .ifPresent(c -> {
                            events.creditNoteIssued(original, c);
                            existing.add(c);
                        }));
        return existing;
    }

    /** What a full cancellation does to one sales invoice (pure, see {@link InvoiceService#correctOrderInFull}). */
    enum CancelAction { CORRECT, CANCEL, NONE }

    static CancelAction cancelAction(Invoice inv) {
        if (inv.getStatus().isTerminal()) {
            return CancelAction.NONE;
        }
        if (inv.getPaid().signum() == 0 && inv.getCredited().signum() == 0 && inv.getStatus().isOpen()) {
            return CancelAction.CANCEL;
        }
        return inv.getGross().subtract(inv.getCredited()).signum() > 0 ? CancelAction.CORRECT : CancelAction.NONE;
    }

    public static final String ORDER_CANCELLED = "ORDER_CANCELLED";

    /** Line text of a correction for the reason codes of billing-commands.md. */
    static String reasonLabel(String reason) {
        if (reason == null) {
            return "";
        }
        return switch (reason) {
            case "DISPUTE_CREDIT", "DISPUTE_REFUND" -> " — reklamacja";
            case ORDER_CANCELLED -> " — anulowanie zamówienia";
            default -> " — " + reason;
        };
    }

    Invoice issueCorrection(Invoice original, BigDecimal amountGross, String reason, String disputeNumber) {
        BigDecimal amount = Amounts.scale(amountGross);
        BigDecimal remaining = original.getGross().subtract(original.getCredited());
        if (amount.signum() <= 0 || amount.compareTo(remaining) > 0) {
            throw new ValidationException(CREDIT_NOTE_EXCEEDS_INVOICE,
                    "Credit note " + amount + " must be in (0, " + Amounts.str(remaining) + "]");
        }
        BigDecimal rate = original.getLines().isEmpty() ? BigDecimal.valueOf(23) : original.getLines().getFirst().getVatRate();
        BigDecimal net = InvoiceCalculator.netOfGross(amount, rate);
        String name = "Korekta do faktury " + original.getNumber() + reasonLabel(reason);
        CompanyProfile issuer = snapshotIssuer(original);
        CompanyProfile buyer = snapshotBuyer(original);
        Invoice correction = factory.create(new InvoiceFactory.Spec(InvoiceKind.CORRECTION, issuer, buyer,
                original.getSellerName(), original.getOrderId(), original.getOrderNumber(), original.getSaleDate(), null,
                List.of(new InvoiceCalculator.LineInput(null, truncate(name), BigDecimal.ONE.negate(), "kpl.", net, rate,
                        null, null))));
        // VAT of the correction must make the gross exactly −amount (gross is what was agreed): adjust the rounding.
        correction.setGross(amount.negate());
        correction.setVat(amount.negate().subtract(correction.getNet()));
        correction.getLines().getFirst().setGross(amount.negate());
        correction.getLines().getFirst().setVat(correction.getVat());
        correction.setCorrectsInvoiceId(original.getId());
        correction.setDisputeNumber(disputeNumber);
        correction.setReason(reason);
        invoices.save(correction);

        original.setCredited(Amounts.scale(original.getCredited().add(amount)));
        original.setStatus(InvoiceStateMachine.afterCredit(original.getStatus(), original.getCredited(),
                original.getGross(), original.getPaid()));
        documents.store(correction);
        commissions.accrueCorrection(original, correction);
        events.creditNoteIssued(original, correction);
        return correction;
    }

    /** TRANSPORT invoice to the warehouse owner for an inter-warehouse transfer (once per transfer, T-BIL-11). */
    @Transactional
    public Optional<Invoice> invoiceTransfer(Commands.TransferDelivered t) {
        if (t.transferId() == null || t.ownerCompanyId() == null || !Amounts.positive(t.priceNet())) {
            log.info("Transfer delivery without price/owner, no invoice: {}", t);
            return Optional.empty();
        }
        Optional<Invoice> existing = invoices.findByTransferId(t.transferId());
        if (existing.isPresent()) {
            return existing;
        }
        CompanyProfile platform = companies.resolve(new CompanyData(props.platform().companyId(), null, null, null, null));
        CompanyProfile owner = companies.resolve(new CompanyData(t.ownerCompanyId(), null, null, null, null));
        String ref = t.transferNumber() != null ? t.transferNumber() : t.transferId().toString();
        Invoice inv = factory.create(new InvoiceFactory.Spec(InvoiceKind.TRANSPORT, platform, owner, platform.getName(),
                null, ref, t.deliveredAt() == null ? null : t.deliveredAt().atZone(NexlifyTime.ZONE).toLocalDate(),
                clock.instant().plus(Duration.ofDays(props.commission().invoicePaymentDays())),
                List.of(new InvoiceCalculator.LineInput(null, "Usługa transportowa — przesunięcie międzymagazynowe " + ref,
                        BigDecimal.ONE, "usł.", t.priceNet(), props.platform().transportVatRate(), null, null))));
        inv.setTransferId(t.transferId());
        inv.setSourceType(InvoiceSourceType.TRANSFER);
        invoices.save(inv);
        documents.store(inv);
        events.invoiceIssued(inv);
        return Optional.of(inv);
    }

    /** Daily job body: ISSUED / PARTIALLY_PAID past due → OVERDUE + InvoiceOverdue. */
    @Transactional
    public int markOverdue() {
        Instant now = clock.instant();
        int count = 0;
        for (Invoice inv : invoices.findDue(List.of(InvoiceStatus.ISSUED, InvoiceStatus.PARTIALLY_PAID),
                List.of(InvoiceKind.GOODS, InvoiceKind.TRANSPORT, InvoiceKind.COMMISSION), now)) {
            if (!InvoiceStateMachine.becomesOverdue(inv.getStatus()) || inv.balance().signum() == 0) {
                continue;
            }
            inv.setStatus(InvoiceStateMachine.transition(inv.getStatus(), InvoiceStatus.OVERDUE));
            long days = Math.max(1, Duration.between(inv.getDueAt(), now).toDays());
            events.invoiceOverdue(inv, days);
            count++;
        }
        return count;
    }

    private static CompanyProfile snapshotIssuer(Invoice inv) {
        return new CompanyProfile(inv.getIssuerCompanyId(), inv.getIssuerName(), inv.getIssuerNip(), inv.getIssuerAddress(),
                inv.getIssuerIban());
    }

    private static CompanyProfile snapshotBuyer(Invoice inv) {
        return new CompanyProfile(inv.getBuyerCompanyId(), inv.getBuyerName(), inv.getBuyerNip(), inv.getBuyerAddress(), "");
    }

    private static String truncate(String s) {
        return s.length() > 250 ? s.substring(0, 250) : s;
    }
}
