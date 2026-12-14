package com.marianciuc.nexifly.billing.messaging;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.payment.Payment;
import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.commons.money.Money;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * {@code billing-events} (vault 06 §4.4, 35 §10) through the outbox, inside the caller's transaction. Order-scoped
 * events use {@code aggregateType=Order}, {@code aggregateId=orderId} (= Kafka key) so the saga sees them in
 * order per order; tenant = buyer company (seller for commission events).
 */
@Component
@RequiredArgsConstructor
public class BillingEventPublisher {

    private final OutboxWriter outbox;

    public void invoiceIssued(Invoice inv) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", inv.getOrderId());
        p.put("orderNumber", inv.getOrderNumber());
        p.put("invoiceId", inv.getId());
        p.put("invoiceNumber", inv.getNumber());
        p.put("kind", inv.getKind().name());
        p.put("issuerCompanyId", inv.getIssuerCompanyId());
        p.put("buyerCompanyId", inv.getBuyerCompanyId());
        p.put("gross", money(inv.getGross()));
        p.put("dueAt", inv.getDueAt());
        if (inv.getPeriod() != null) p.put("period", inv.getPeriod());
        if (inv.getTransferId() != null) p.put("transferId", inv.getTransferId());
        UUID key = inv.getOrderId() != null ? inv.getOrderId() : inv.getId();
        write(inv.getOrderId() != null ? "Order" : "Invoice", key, BillingTopics.INVOICE_ISSUED, inv.getBuyerCompanyId(), p);
    }

    public void paymentReceived(Invoice inv, Payment payment) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", inv.getOrderId());
        p.put("orderNumber", inv.getOrderNumber());
        p.put("invoiceId", inv.getId());
        p.put("invoiceNumber", inv.getNumber());
        p.put("issuerCompanyId", inv.getIssuerCompanyId());
        java.util.UUID paymentId = payment.getId(); p.put("paymentId", paymentId);
        p.put("method", payment.getMethod().name());
        p.put("amount", money(payment.getAmount()));
        p.put("invoicePaid", money(inv.getPaid()));
        p.put("invoiceBalance", money(inv.balance()));
        write("Order", orderKey(inv), BillingTopics.PAYMENT_RECEIVED, inv.getBuyerCompanyId(), p); spring.publishEvent(new com.marianciuc.nexifly.billing.event.PaymentSettled(paymentId));
    }

    public void orderPaymentCompleted(UUID orderId, String orderNumber, UUID sellerCompanyId, UUID buyerCompanyId,
                                      BigDecimal paidTotal, Instant completedAt) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", orderId);
        p.put("orderNumber", orderNumber);
        p.put("sellerCompanyId", sellerCompanyId);
        p.put("buyerCompanyId", buyerCompanyId);
        p.put("paidTotal", money(paidTotal));
        p.put("completedAt", completedAt);
        write("Order", orderId, BillingTopics.ORDER_PAYMENT_COMPLETED, buyerCompanyId, p);
    }

    public void paymentFailed(UUID orderId, String orderNumber, UUID buyerCompanyId, UUID invoiceId, UUID paymentId,
                              String failureCode) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", orderId);
        p.put("orderNumber", orderNumber);
        p.put("invoiceId", invoiceId);
        p.put("paymentId", paymentId);
        p.put("failureCode", failureCode);
        p.put("failureMessage", failureMessage(failureCode));
        write("Order", orderId, BillingTopics.PAYMENT_FAILED, buyerCompanyId, p);
    }

    public void invoiceOverdue(Invoice inv, long daysOverdue) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", inv.getOrderId());
        p.put("orderNumber", inv.getOrderNumber());
        p.put("invoiceId", inv.getId());
        p.put("invoiceNumber", inv.getNumber());
        p.put("balance", money(inv.balance()));
        p.put("daysOverdue", daysOverdue);
        write("Order", orderKey(inv), BillingTopics.INVOICE_OVERDUE, inv.getBuyerCompanyId(), p);
    }

    public void invoiceCancelled(Invoice inv) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", inv.getOrderId());
        p.put("invoiceId", inv.getId());
        // additive: CANCELLED (nothing paid) or CORRECTED (paid invoice corrected by an FK, vault 11 §3)
        p.put("invoiceStatus", inv.getStatus().name());
        write("Order", orderKey(inv), BillingTopics.INVOICE_CANCELLED, inv.getBuyerCompanyId(), p);
    }

    public void creditNoteIssued(Invoice original, Invoice correction) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", original.getOrderId());
        p.put("creditNoteId", correction.getId());
        p.put("creditNoteNumber", correction.getNumber());
        p.put("invoiceId", original.getId());
        p.put("invoiceKind", original.getKind().name());
        // additive: status of the corrected invoice after this credit note (CORRECTED for a 100 % correction)
        p.put("invoiceStatus", original.getStatus().name());
        p.put("gross", money(correction.getGross()));
        write("Order", orderKey(original), BillingTopics.CREDIT_NOTE_ISSUED, original.getBuyerCompanyId(), p);
    }

    public void refundCompleted(UUID orderId, UUID buyerCompanyId, BigDecimal amount, String stripeRefundId, String reason) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", orderId);
        p.put("amount", money(amount));
        p.put("stripeRefundId", stripeRefundId);
        p.put("reason", reason);
        write("Order", orderId, BillingTopics.REFUND_COMPLETED, buyerCompanyId, p); spring.publishEvent(new com.marianciuc.nexifly.billing.event.RefundCompleted(orderId, amount, stripeRefundId));
    }

    public void commissionAccrued(UUID orderId, UUID sellerCompanyId, BigDecimal goodsNet, BigDecimal commissionNet,
                                  String period) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", orderId);
        p.put("sellerCompanyId", sellerCompanyId);
        p.put("goodsNet", money(goodsNet));
        p.put("commissionNet", money(commissionNet));
        p.put("period", period);
        write("Order", orderId, BillingTopics.COMMISSION_ACCRUED, sellerCompanyId, p);
    }

    public void commissionRateChanged(String categoryId, BigDecimal from, BigDecimal to, java.time.LocalDate validFrom,
                                      UUID changeId) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("categoryId", categoryId);
        p.put("fromRatePct", from);
        p.put("toRatePct", to);
        p.put("validFrom", validFrom.toString());
        write("CommissionRate", changeId, BillingTopics.COMMISSION_RATE_CHANGED, null, p);
    }

    static String failureMessage(String code) {
        if (code == null) return null;
        return switch (code) {
            case "EXPIRED" -> "Checkout session expired";
            case "CANCELLED" -> "Payment cancelled";
            case "CARD_DECLINED" -> "Card declined";
            default -> "Payment failed: " + code;
        };
    }

    private void write(String aggregateType, UUID aggregateId, String eventType, UUID tenantId, Object payload) {
        outbox.write(aggregateType, aggregateId, BillingTopics.BILLING_EVENTS, eventType, 1, tenantId, payload);
    }

    private static UUID orderKey(Invoice inv) {
        return inv.getOrderId() != null ? inv.getOrderId() : inv.getId();
    }

    private static Money money(BigDecimal amount) {
        return new Money(Amounts.scale(amount), Money.PLN);
    }

    /** Spring events for in-service listeners ({@code connect}); declared last so no source line above moves. */
    private final org.springframework.context.ApplicationEventPublisher spring;
}
