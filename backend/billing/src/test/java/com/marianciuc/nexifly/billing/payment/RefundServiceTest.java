package com.marianciuc.nexifly.billing.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.invoice.DocumentNumbers;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.messaging.BillingEventPublisher;
import com.marianciuc.nexifly.billing.messaging.Commands;
import com.marianciuc.nexifly.billing.payment.gateway.PaymentGateway;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.marianciuc.nexifly.billing.BillingFixtures.CLOCK;
import static com.marianciuc.nexifly.billing.BillingFixtures.NOW;
import static com.marianciuc.nexifly.billing.BillingFixtures.PLATFORM;
import static com.marianciuc.nexifly.billing.BillingFixtures.invoice;
import static com.marianciuc.nexifly.billing.BillingFixtures.money;
import static com.marianciuc.nexifly.billing.BillingFixtures.payment;
import static com.marianciuc.nexifly.billing.BillingFixtures.props;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** RefundPayment LIFO split (vault 11 §4.4), Stripe vs MANUAL parts, SCR-608 execution and charge.refunded. */
class RefundServiceTest {

    private final RefundRepository refunds = mock(RefundRepository.class);
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final OrderPaymentRepository orderPayments = mock(OrderPaymentRepository.class);
    private final InvoiceRepository invoices = mock(InvoiceRepository.class);
    private final PaymentGateway gateway = mock(PaymentGateway.class);
    private final DocumentNumbers numbers = mock(DocumentNumbers.class);
    private final BillingEventPublisher events = mock(BillingEventPublisher.class);
    private final RefundService service = new RefundService(refunds, payments, orderPayments, invoices, gateway, numbers,
            events, props(), CLOCK);

    private final UUID order = UUID.randomUUID();
    private final UUID buyer = UUID.randomUUID();
    private Invoice goods;

    @BeforeEach
    void setUp() {
        when(numbers.next(PLATFORM, "ZW")).thenReturn("ZW/1/2026", "ZW/2/2026", "ZW/3/2026");
        when(refunds.save(any(Refund.class))).thenAnswer(inv -> inv.getArgument(0));
        goods = invoice(InvoiceKind.GOODS, InvoiceStatus.PAID, "1000", "1230", "1230", NOW);
        goods.setOrderId(order);
        goods.setOrderNumber("ZAM-1");
        goods.setBuyerCompanyId(buyer);
        goods.setBuyerName("Pomorze Bud");
        when(invoices.lockByOrderId(order)).thenReturn(List.of(goods));
    }

    @Test
    void cancellationRefundIsSpreadNewestFirstStripeAutomaticTransferManual() {
        Payment older = payment(goods.getId(), Payment.Method.BANK_TRANSFER, Payment.Status.SUCCEEDED, "730", Instant.parse("2026-03-01T10:00:00Z"));
        Payment newer = stripePayment("500", Instant.parse("2026-03-10T10:00:00Z"));
        OrderPayment op = new OrderPayment();
        op.setCardLast4("4242");
        when(orderPayments.findById(newer.getOrderPaymentId())).thenReturn(Optional.of(op));
        when(payments.findByInvoiceIdIn(any())).thenReturn(List.of(older, newer));
        when(gateway.refund(eq("pi_1"), eq(money("500")), anyString())).thenReturn(new PaymentGateway.RefundResult("re_1", "succeeded"));

        List<Refund> parts = service.refundForOrder(new Commands.RefundPayment(order, new BigDecimal("600"), null, null));

        assertThat(parts).hasSize(2);
        Refund stripe = parts.get(0);
        assertThat(stripe.getNumber()).isEqualTo("ZW/1/2026");
        assertThat(stripe.getMode()).isEqualTo("STRIPE");
        assertThat(stripe.getStatus()).isEqualTo(Refund.REFUNDED);
        assertThat(stripe.getAmount()).isEqualTo(money("500"));
        assertThat(stripe.getCardLast4()).isEqualTo("4242");
        assertThat(stripe.getBasisKind()).isEqualTo("CANCELLED_ORDER");
        assertThat(stripe.getBasis()).isEqualTo("ZAM-1");
        assertThat(stripe.getReason()).isEqualTo("REFUND");
        assertThat(stripe.getRefundedAt()).isEqualTo(NOW);
        assertThat(newer.getStatus()).isEqualTo(Payment.Status.REFUNDED);
        Refund manual = parts.get(1);
        assertThat(manual.getMode()).isEqualTo("MANUAL");
        assertThat(manual.getStatus()).isEqualTo(Refund.TO_DO);
        assertThat(manual.getAmount()).isEqualTo(money("100"));
        assertThat(manual.getCardLast4()).isEmpty();
        assertThat(older.getRefundedAmount()).isEqualTo(money("0")); // not yet sent back
        verify(events).refundCompleted(order, buyer, money("500"), "re_1", "REFUND");
    }

    @Test
    void disputeRefundIsAlwaysManualAndCarriesTheDisputeNumber() {
        Payment card = stripePayment("1230", NOW);
        when(payments.findByInvoiceIdIn(any())).thenReturn(List.of(card));

        List<Refund> parts = service.refundForOrder(new Commands.RefundPayment(order, new BigDecimal("2000"), "DISPUTE_RESOLVED", "SP/7/2026"));

        assertThat(parts).singleElement().satisfies(r -> {
            assertThat(r.getMode()).isEqualTo("MANUAL");
            assertThat(r.getBasisKind()).isEqualTo("DISPUTE");
            assertThat(r.getBasis()).isEqualTo("SP/7/2026");
            assertThat(r.getAmount()).isEqualTo(money("1230")); // capped at what was paid
            assertThat(r.getReason()).isEqualTo("DISPUTE_RESOLVED");
        });
        verifyNoInteractions(gateway, events);
    }

    @Test
    void failedStripeRefundBecomesAManualToDoAndPendingStaysProcessing() {
        Payment a = stripePayment("100", Instant.parse("2026-03-10T10:00:00Z"));
        Payment b = stripePayment("100", Instant.parse("2026-03-09T10:00:00Z"));
        when(payments.findByInvoiceIdIn(any())).thenReturn(List.of(a, b));
        when(gateway.refund(anyString(), any(), anyString()))
                .thenReturn(new PaymentGateway.RefundResult(null, "failed"))
                .thenReturn(new PaymentGateway.RefundResult("re_p", "pending"));

        List<Refund> parts = service.refundForOrder(new Commands.RefundPayment(order, new BigDecimal("200"), "X".repeat(80), null));

        assertThat(parts.get(0).getMode()).isEqualTo("MANUAL");
        assertThat(parts.get(0).getStatus()).isEqualTo(Refund.TO_DO);
        assertThat(parts.get(1).getMode()).isEqualTo("STRIPE");
        assertThat(parts.get(1).getStatus()).isEqualTo(Refund.PROCESSING);
        assertThat(parts.get(1).getStripeRefundId()).isEqualTo("re_p");
        assertThat(parts.get(0).getReason()).hasSize(64);
        verify(events, never()).refundCompleted(any(), any(), any(), any(), any());
    }

    @Test
    void resendRepublishesCompletedPartsAndCreatesNothing() {
        Refund done = refund(Refund.REFUNDED, "REFUND", null);
        done.setStripeRefundId("re_1");
        Refund todo = refund(Refund.TO_DO, "REFUND", null);
        Refund otherReason = refund(Refund.REFUNDED, "LATE_PAYMENT", null);
        when(refunds.findByOrderId(order)).thenReturn(List.of(done, todo, otherReason));

        List<Refund> out = service.refundForOrder(new Commands.RefundPayment(order, BigDecimal.TEN, null, null));

        assertThat(out).containsExactly(done, todo);
        verify(events).refundCompleted(order, buyer, money("10"), "re_1", "REFUND");
        verify(refunds, never()).save(any());
    }

    @Test
    void orderWithoutInvoicesIsNotFoundAndOverRefundIsCappedAtTheMoney() {
        UUID unknown = UUID.randomUUID();
        when(invoices.lockByOrderId(unknown)).thenReturn(List.of());
        assertThatThrownBy(() -> service.refundForOrder(new Commands.RefundPayment(unknown, BigDecimal.ONE, null, null)))
                .isInstanceOf(NotFoundException.class);

        when(payments.findByInvoiceIdIn(any())).thenReturn(List.of());
        assertThat(service.refundForOrder(new Commands.RefundPayment(order, BigDecimal.ONE, "R2", null))).isEmpty();
    }

    @Test
    void latePaymentRefundIsAutomaticForStripe() {
        Payment late = stripePayment("50", NOW);
        when(gateway.refund(eq("pi_1"), eq(money("50")), anyString())).thenReturn(new PaymentGateway.RefundResult("re_l", "succeeded"));

        Refund r = service.refundLatePayment(goods, late, money("50"));

        assertThat(r.getReason()).isEqualTo(RefundService.REASON_LATE_PAYMENT);
        assertThat(r.getStatus()).isEqualTo(Refund.REFUNDED);
        assertThat(late.getRefundedAmount()).isEqualTo(money("50"));
    }

    @Test
    void executeSendsStripePartsAndConfirmsTransferPartsOffline() {
        Payment card = stripePayment("100", NOW);
        Refund stripeTodo = refund(Refund.TO_DO, "DISPUTE", card.getId());
        when(refunds.findById(stripeTodo.getId())).thenReturn(Optional.of(stripeTodo));
        when(payments.findById(card.getId())).thenReturn(Optional.of(card));
        when(gateway.refund("pi_1", money("10"), stripeTodo.getId().toString()))
                .thenReturn(new PaymentGateway.RefundResult("re_x", "succeeded"));
        UUID officer = UUID.randomUUID();

        Refund done = service.execute(stripeTodo.getId(), officer);

        assertThat(done.getStatus()).isEqualTo(Refund.REFUNDED);
        assertThat(done.getStripeRefundId()).isEqualTo("re_x");
        assertThat(done.getExecutedBy()).isEqualTo(officer);
        assertThat(card.getRefundedAmount()).isEqualTo(money("10"));
        assertThat(card.getStatus()).isEqualTo(Payment.Status.PARTIALLY_REFUNDED);

        Refund offline = refund(Refund.TO_DO, "REFUND", null);
        when(refunds.findById(offline.getId())).thenReturn(Optional.of(offline));
        assertThat(service.execute(offline.getId(), officer).getStatus()).isEqualTo(Refund.REFUNDED);
        verify(events).refundCompleted(order, buyer, money("10"), null, "REFUND");
    }

    @Test
    void executeRejectsDoneRefundsFailedAndPendingStripeCalls() {
        Refund done = refund(Refund.REFUNDED, "REFUND", null);
        when(refunds.findById(done.getId())).thenReturn(Optional.of(done));
        assertThatThrownBy(() -> service.execute(done.getId(), null))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(BillingErrors.REFUND_ALREADY_EXECUTED));

        UUID missing = UUID.randomUUID();
        when(refunds.findById(missing)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.execute(missing, null)).isInstanceOf(NotFoundException.class);

        Payment card = stripePayment("100", NOW);
        when(payments.findById(card.getId())).thenReturn(Optional.of(card));
        Refund failing = refund(Refund.TO_DO, "REFUND", card.getId());
        when(refunds.findById(failing.getId())).thenReturn(Optional.of(failing));
        when(gateway.refund(eq("pi_1"), any(), eq(failing.getId().toString()))).thenReturn(new PaymentGateway.RefundResult(null, "failed"));
        assertThatThrownBy(() -> service.execute(failing.getId(), null))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.getCode()).isEqualTo(BillingErrors.PAYMENT_GATEWAY_ERROR));

        Refund pending = refund(Refund.TO_DO, "REFUND", card.getId());
        when(refunds.findById(pending.getId())).thenReturn(Optional.of(pending));
        when(gateway.refund(eq("pi_1"), any(), eq(pending.getId().toString()))).thenReturn(new PaymentGateway.RefundResult("re_p", "pending"));
        assertThat(service.execute(pending.getId(), null).getStatus()).isEqualTo(Refund.PROCESSING);
        assertThat(card.getRefundedAmount()).isEqualTo(money("0"));
        verifyNoInteractions(events);
    }

    @Test
    void chargeRefundedCompletesOnlyAProcessingRefund() {
        Payment card = stripePayment("100", NOW);
        Refund processing = refund(Refund.PROCESSING, "REFUND", card.getId());
        Refund done = refund(Refund.REFUNDED, "REFUND", null);
        when(refunds.findFirstByStripeRefundId("re_p")).thenReturn(Optional.of(processing));
        when(refunds.findFirstByStripeRefundId("re_done")).thenReturn(Optional.of(done));
        when(payments.findById(card.getId())).thenReturn(Optional.of(card));

        service.confirmStripeRefund("re_p");
        service.confirmStripeRefund("re_done");

        assertThat(processing.getStatus()).isEqualTo(Refund.REFUNDED);
        assertThat(card.getRefundedAmount()).isEqualTo(money("10"));
        verify(events).refundCompleted(order, buyer, money("10"), null, "REFUND");
    }

    @Test
    void redeliveryAfterARollbackAsksTheGatewayWithTheSameIdempotencyKey() {
        Payment card = stripePayment("100", NOW);
        when(payments.findByInvoiceIdIn(any())).thenReturn(List.of(card));
        // pending: nothing changes on the payment, and refunds.findByOrderId stays empty, as after a rolled back transaction
        when(gateway.refund(eq("pi_1"), any(), anyString())).thenReturn(new PaymentGateway.RefundResult("re_1", "pending"));

        Refund first = service.refundForOrder(Commands.RefundPayment.allHeld(order, "PAYMENT_TIMEOUT")).getFirst();
        Refund again = service.refundForOrder(Commands.RefundPayment.allHeld(order, "PAYMENT_TIMEOUT")).getFirst();

        assertThat(again.getId()).isEqualTo(first.getId());
        verify(gateway, org.mockito.Mockito.times(2)).refund("pi_1", money("100"), first.getId().toString());
    }

    @Test
    void openRefundsAreNotPromisedTwiceWhateverTheReason() {
        Payment card = stripePayment("100", NOW);
        when(payments.findByInvoiceIdIn(any())).thenReturn(List.of(card));
        Refund open = refund(Refund.TO_DO, "PAYMENT_TIMEOUT", card.getId()); // 10 of the 100
        when(refunds.findByOrderId(order)).thenReturn(List.of(open));
        when(gateway.refund(anyString(), any(), anyString())).thenReturn(new PaymentGateway.RefundResult("re_1", "pending"));

        assertThat(service.refundForOrder(new Commands.RefundPayment(order, new BigDecimal("100"), "OTHER", null)))
                .singleElement().satisfies(r -> assertThat(r.getAmount()).isEqualTo(money("90")));
        open.setAmount(money("100"));
        assertThat(service.refundForOrder(new Commands.RefundPayment(order, new BigDecimal("100"), "OTHER", null))).isEmpty();
        assertThat(service.refundForOrder(Commands.RefundPayment.allHeld(order, "BUYER"))).isEmpty();
        assertThat(service.refundForOrder(Commands.RefundPayment.allHeld(order, "PAYMENT_TIMEOUT"))).containsExactly(open);
        verify(refunds, org.mockito.Mockito.times(1)).save(any()); // only the 90 above
    }

    @Test
    void cancellationOfAnUnpaidOrderRefundsNothing() {
        when(payments.findByInvoiceIdIn(any())).thenReturn(List.of());
        assertThat(service.refundForOrder(Commands.RefundPayment.allHeld(order, "BUYER"))).isEmpty();
        verifyNoInteractions(gateway, events);
    }

    @Test
    void refundPaymentMessageWithoutAnAmountIsRejectedAndNeverMeansEverything() {
        var payload = tools.jackson.databind.json.JsonMapper.builder().build()
                .readTree("{\"orderId\":\"" + order + "\",\"reason\":\"PAYMENT_TIMEOUT\"}");
        assertThatThrownBy(() -> Commands.refundPayment(payload)).isInstanceOf(IllegalArgumentException.class);
    }

    private Payment stripePayment(String amount, Instant bookedAt) {
        Payment p = payment(goods.getId(), Payment.Method.STRIPE, Payment.Status.SUCCEEDED, amount, bookedAt);
        p.setStripePaymentIntentId("pi_1");
        p.setOrderPaymentId(UUID.randomUUID());
        return p;
    }

    private Refund refund(String status, String reason, UUID paymentId) {
        Refund r = new Refund();
        r.setId(UUID.randomUUID());
        r.setNumber("ZW/9/2026");
        r.setOrderId(order);
        r.setBuyerCompanyId(buyer);
        r.setAmount(money("10"));
        r.setStatus(status);
        r.setReason(reason);
        r.setPaymentId(paymentId);
        return r;
    }
}
