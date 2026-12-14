package com.marianciuc.nexifly.billing.payment;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceStateMachine;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.messaging.BillingEventPublisher;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Books a succeeded payment on its invoice (I1, I4, FSM) and emits {@code PaymentReceived}; emits
 * {@code OrderPaymentCompleted} exactly when the last open invoice of the order became PAID (T-BIL-03).
 */
@Component
@RequiredArgsConstructor
public class Settlement {

    private final InvoiceRepository invoices;
    private final BillingEventPublisher events;
    private final Clock clock;
    private final ApplicationEventPublisher publisher;

    /** @return true when the invoice turned PAID */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean settle(Invoice inv, Payment payment, Instant bookedAt) {
        InvoiceStatus before = inv.getStatus();
        inv.setPaid(Amounts.scale(inv.getPaid().add(payment.getAmount())));
        inv.setStatus(InvoiceStateMachine.afterPayment(before, inv.getPaid(), inv.payable()));
        payment.setStatus(Payment.Status.SUCCEEDED);
        payment.setBookedAt(bookedAt != null ? bookedAt : clock.instant());
        events.paymentReceived(inv, payment);
        publisher.publishEvent(new PaymentSettled(payment.getId(), payment.getMethod(), inv.getId(), inv.getOrderId(),
                inv.getOrderNumber(), inv.getIssuerCompanyId(), inv.getKind() == InvoiceKind.GOODS, payment.getAmount(),
                inv.getGross(), inv.getCommissionNet(), payment.getStripePaymentIntentId()));
        return before != InvoiceStatus.PAID && inv.getStatus() == InvoiceStatus.PAID;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void completeOrderIfPaid(UUID orderId) {
        if (orderId == null) {
            return;
        }
        List<Invoice> orderInvoices = invoices.findByOrderIdOrderByKindAsc(orderId).stream()
                .filter(i -> (i.getKind() == InvoiceKind.GOODS || i.getKind() == InvoiceKind.TRANSPORT)
                        && i.getTransferId() == null && i.getStatus() != InvoiceStatus.CANCELLED)
                .toList();
        if (orderInvoices.isEmpty() || !orderInvoices.stream().allMatch(i -> i.getStatus() == InvoiceStatus.PAID)) {
            return;
        }
        BigDecimal paid = orderInvoices.stream().map(Invoice::getPaid).reduce(Amounts.ZERO, BigDecimal::add);
        UUID seller = orderInvoices.stream().filter(i -> i.getKind() == InvoiceKind.GOODS)
                .map(Invoice::getIssuerCompanyId).findFirst().orElse(null);
        events.orderPaymentCompleted(orderId, orderInvoices.getFirst().getOrderNumber(), seller,
                orderInvoices.getFirst().getBuyerCompanyId(), paid, clock.instant());
    }
}
