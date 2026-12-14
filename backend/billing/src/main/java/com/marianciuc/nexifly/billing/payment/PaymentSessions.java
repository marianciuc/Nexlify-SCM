package com.marianciuc.nexifly.billing.payment;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.payment.gateway.PaymentGateway;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Closes open checkouts of an order (CancelInvoices, vault 11 §4.4a): Session.expire + payment CANCELLED. */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentSessions {

    private final OrderPaymentRepository orderPayments;
    private final PaymentRepository payments;
    private final PaymentGateway gateway;
    private final Clock clock;

    @Transactional(propagation = Propagation.MANDATORY)
    public void cancelOpenForOrder(UUID orderId, String failureCode) {
        for (OrderPayment op : orderPayments.findByOrderIdAndStatusIn(orderId,
                List.of(OrderPayment.PENDING, OrderPayment.PROCESSING))) {
            if (op.getStripeSessionId() != null && gateway.name().equals(op.getGateway())) {
                gateway.expireCheckout(op.getStripeSessionId());
            }
            close(op, OrderPayment.CANCELLED, failureCode);
        }
    }

    /**
     * A new full-balance card/P24 checkout for the order supersedes the buyer's own abandoned ones that never reached the
     * gateway's confirmation (PENDING, not PROCESSING): their session is expired and the held amount released, so
     * "Opłać teraz" after closing the Stripe tab does not answer 422 PAYMENT_AMOUNT_EXCEEDED for 30 minutes.
     * No PaymentFailed is published (the order stays AWAITING_PAYMENT).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void supersedePending(UUID orderId, UUID buyerCompanyId) {
        for (OrderPayment op : orderPayments.findByOrderIdAndStatusIn(orderId, List.of(OrderPayment.PENDING))) {
            if (!buyerCompanyId.equals(op.getBuyerCompanyId()) || "transfer".equals(op.getMethod())) {
                continue;
            }
            if (op.getStripeSessionId() != null && gateway.name().equals(op.getGateway())) {
                gateway.expireCheckout(op.getStripeSessionId());
            }
            close(op, OrderPayment.CANCELLED, "SUPERSEDED");
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void close(OrderPayment op, String status, String failureCode) {
        op.setStatus(status);
        op.setFailureCode(failureCode);
        op.setCompletedAt(clock.instant());
        for (Payment p : payments.findByOrderPaymentId(op.getId())) {
            if (p.getStatus().open()) {
                p.setStatus(OrderPayment.CANCELLED.equals(status) ? Payment.Status.CANCELLED : Payment.Status.FAILED);
                p.setFailureCode(failureCode);
            }
        }
    }
}
