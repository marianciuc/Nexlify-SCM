package com.marianciuc.nexifly.billing.payment;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.config.BillingProperties;
import com.marianciuc.nexifly.billing.invoice.DocumentNumbers;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.messaging.BillingEventPublisher;
import com.marianciuc.nexifly.billing.messaging.Commands;
import com.marianciuc.nexifly.billing.payment.gateway.PaymentGateway;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * RefundPayment (vault 11 §4.4): the amount is spread over the order's settled payments, newest first (LIFO).
 * Stripe parts are refunded automatically ({@code Refund.create}); bank-transfer parts and dispute refunds become a
 * MANUAL "to do" for the finance officer (SCR-608). {@code RefundCompleted} is published per completed part.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RefundService {

    public static final String REASON_LATE_PAYMENT = "LATE_PAYMENT";

    private final RefundRepository refunds;
    private final PaymentRepository payments;
    private final OrderPaymentRepository orderPayments;
    private final InvoiceRepository invoices;
    private final PaymentGateway gateway;
    private final DocumentNumbers numbers;
    private final BillingEventPublisher events;
    private final BillingProperties props;
    private final Clock clock;
    private final ApplicationEventPublisher publisher;

    /**
     * Idempotent by the natural key orderId + reason (billing-commands.md): a resend re-publishes
     * {@code RefundCompleted} for the parts already refunded and creates nothing new.
     */
    @Transactional
    public List<Refund> refundForOrder(Commands.RefundPayment cmd) {
        String reasonKey = cmd.reason() == null ? "REFUND" : cmd.reason();
        List<Refund> previous = refunds.findByOrderId(cmd.orderId()).stream()
                .filter(r -> reasonKey.equals(r.getReason())).toList();
        if (!previous.isEmpty()) {
            previous.stream().filter(r -> Refund.REFUNDED.equals(r.getStatus()))
                    .forEach(r -> events.refundCompleted(r.getOrderId(), r.getBuyerCompanyId(), r.getAmount(),
                            r.getStripeRefundId(), r.getReason()));
            return previous;
        }
        List<Invoice> orderInvoices = invoices.lockByOrderId(cmd.orderId()).stream()
                .filter(i -> i.getKind() == InvoiceKind.GOODS || i.getKind() == InvoiceKind.TRANSPORT).toList();
        if (orderInvoices.isEmpty()) {
            throw new NotFoundException("No invoices for order " + cmd.orderId());
        }
        Map<UUID, Invoice> byId = orderInvoices.stream().collect(Collectors.toMap(Invoice::getId, Function.identity()));
        List<Payment> settled = payments.findByInvoiceIdIn(byId.keySet()).stream()
                .filter(p -> p.refundable().signum() > 0)
                .sorted(Comparator.comparing(Payment::getBookedAt, Comparator.nullsFirst(Comparator.naturalOrder())).reversed())
                .toList();
        boolean dispute = cmd.disputeNumber() != null || (cmd.reason() != null && cmd.reason().toUpperCase().contains("DISPUTE"));
        BigDecimal left = Amounts.scale(cmd.amount());
        List<Refund> parts = new ArrayList<>();
        for (Payment p : settled) {
            if (left.signum() <= 0) {
                break;
            }
            BigDecimal part = p.refundable().min(left);
            left = left.subtract(part);
            Invoice inv = byId.get(p.getInvoiceId());
            parts.add(refundPart(inv, p, part, cmd.reason() == null ? "REFUND" : cmd.reason(),
                    dispute ? "DISPUTE" : "CANCELLED_ORDER", dispute ? cmd.disputeNumber() : null, !dispute));
        }
        if (left.signum() > 0) {
            log.warn("RefundPayment for order {} exceeds refundable money by {}", cmd.orderId(), left);
        }
        return parts;
    }

    /** Payment that arrived after the invoice was cancelled (vault 11 §4.4a): refund it right away. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Refund refundLatePayment(Invoice inv, Payment payment, BigDecimal amount) {
        return refundPart(inv, payment, amount, REASON_LATE_PAYMENT, "CANCELLED_ORDER", null, true);
    }

    private Refund refundPart(Invoice inv, Payment p, BigDecimal amount, String reason, String basisKind,
                              String disputeNumber, boolean automatic) {
        Refund r = new Refund();
        r.setId(UUID.randomUUID());
        r.setNumber(numbers.next(props.platform().companyId(), "ZW"));
        r.setOrderId(inv.getOrderId());
        r.setOrderNumber(inv.getOrderNumber());
        r.setPaymentId(p.getId());
        r.setBasisKind(basisKind);
        r.setBasis(disputeNumber != null ? disputeNumber : inv.getOrderNumber());
        r.setBuyerCompanyId(inv.getBuyerCompanyId());
        r.setBuyerName(inv.getBuyerName());
        r.setAmount(Amounts.scale(amount));
        r.setCardLast4(cardLast4(p));
        r.setReason(reason.length() > 64 ? reason.substring(0, 64) : reason);
        r.setCreatedAt(clock.instant());
        boolean stripe = p.getMethod() == Payment.Method.STRIPE && p.getStripePaymentIntentId() != null;
        if (automatic && stripe) {
            r.setMode("STRIPE");
            r.setStatus(Refund.PROCESSING);
            refunds.save(r);
            PaymentGateway.RefundResult result = gateway.refund(p.getStripePaymentIntentId(), r.getAmount(), r.getId().toString());
            r.setStripeRefundId(result.refundId());
            if (result.succeeded()) {
                complete(r, p);
            } else if ("failed".equals(result.status()) || result.refundId() == null) {
                r.setMode("MANUAL");
                r.setStatus(Refund.TO_DO);
            }
            return r;
        }
        r.setMode("MANUAL");
        r.setStatus(Refund.TO_DO);
        return refunds.save(r);
    }

    /** SCR-608 "Wykonaj zwrot": Stripe parts are sent to Stripe, transfer parts are confirmed as done offline. */
    @Transactional
    public Refund execute(UUID refundId, UUID executedBy) {
        Refund r = refunds.findById(refundId).orElseThrow(() -> new NotFoundException("Refund " + refundId));
        if (Refund.REFUNDED.equals(r.getStatus())) {
            throw new ConflictException(BillingErrors.REFUND_ALREADY_EXECUTED, r.getNumber());
        }
        Payment p = r.getPaymentId() == null ? null : payments.findById(r.getPaymentId()).orElse(null);
        r.setExecutedBy(executedBy);
        if (p != null && p.getMethod() == Payment.Method.STRIPE && p.getStripePaymentIntentId() != null) {
            PaymentGateway.RefundResult result = gateway.refund(p.getStripePaymentIntentId(), r.getAmount(), r.getId().toString());
            if (result.refundId() == null || "failed".equals(result.status())) {
                throw BillingErrors.gateway("Stripe refund failed for " + r.getNumber());
            }
            r.setStripeRefundId(result.refundId());
            if (!result.succeeded()) {
                r.setStatus(Refund.PROCESSING);
                return r;
            }
        }
        complete(r, p);
        return r;
    }

    /** {@code charge.refunded} for a refund still PROCESSING. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void confirmStripeRefund(String stripeRefundId) {
        refunds.findFirstByStripeRefundId(stripeRefundId)
                .filter(r -> Refund.PROCESSING.equals(r.getStatus()))
                .ifPresent(r -> complete(r, r.getPaymentId() == null ? null : payments.findById(r.getPaymentId()).orElse(null)));
    }

    private void complete(Refund r, Payment p) {
        r.setStatus(Refund.REFUNDED);
        r.setRefundedAt(clock.instant());
        if (p != null) {
            BigDecimal room = p.getAmount().subtract(p.getRefundedAmount());
            if (room.signum() > 0) {
                BigDecimal refunded = r.getAmount().min(room);
                p.addRefund(refunded);
                publisher.publishEvent(new PaymentRefunded(p.getId(), refunded, p.getAmount()));
            }
        }
        events.refundCompleted(r.getOrderId(), r.getBuyerCompanyId(), r.getAmount(), r.getStripeRefundId(), r.getReason());
    }

    private String cardLast4(Payment p) {
        if (p.getOrderPaymentId() == null) {
            return "";
        }
        return orderPayments.findById(p.getOrderPaymentId()).map(OrderPayment::getCardLast4).orElse("");
    }
}
