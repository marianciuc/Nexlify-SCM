package com.marianciuc.nexifly.billing.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceLookup;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.messaging.BillingEventPublisher;
import com.marianciuc.nexifly.billing.payment.gateway.PaymentGateway;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ForbiddenException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;

import static com.marianciuc.nexifly.billing.BillingFixtures.CLOCK;
import static com.marianciuc.nexifly.billing.BillingFixtures.NOW;
import static com.marianciuc.nexifly.billing.BillingFixtures.PLATFORM;
import static com.marianciuc.nexifly.billing.BillingFixtures.invoice;
import static com.marianciuc.nexifly.billing.BillingFixtures.login;
import static com.marianciuc.nexifly.billing.BillingFixtures.logout;
import static com.marianciuc.nexifly.billing.BillingFixtures.money;
import static com.marianciuc.nexifly.billing.BillingFixtures.payment;
import static com.marianciuc.nexifly.billing.BillingFixtures.props;
import static com.marianciuc.nexifly.billing.BillingFixtures.user;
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

/**
 * Payments (vault 11 §4.2–§4.4a) with the real {@link Settlement} and {@link PaymentSessions} over mocked repositories:
 * order checkout, gateway outcomes, late payments, expiry, bank transfers and webhook lookups.
 */
class PaymentServiceTest {

    private final InvoiceRepository invoices = mock(InvoiceRepository.class);
    private final InvoiceLookup lookup = mock(InvoiceLookup.class);
    private final OrderPaymentRepository orderPayments = mock(OrderPaymentRepository.class);
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final PaymentGateway gateway = mock(PaymentGateway.class);
    private final RefundService refunds = mock(RefundService.class);
    private final BillingEventPublisher events = mock(BillingEventPublisher.class);
    private final PaymentSessions sessions = new PaymentSessions(orderPayments, payments, gateway, CLOCK);
    private final Settlement settlement = new Settlement(invoices, events, CLOCK, mock(org.springframework.context.ApplicationEventPublisher.class));
    private final PaymentService service = new PaymentService(invoices, lookup, orderPayments, payments, gateway, sessions,
            settlement, refunds, events, props(), CLOCK, mock(PlatformTransactionManager.class));

    private final UUID buyer = UUID.randomUUID();
    private final UUID seller = UUID.randomUUID();
    private final UUID order = UUID.randomUUID();
    private final List<Payment> saved = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(gateway.name()).thenReturn("stripe");
        when(payments.save(any(Payment.class))).thenAnswer(inv -> {
            saved.add(inv.getArgument(0));
            return inv.getArgument(0);
        });
        when(orderPayments.save(any(OrderPayment.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        logout();
    }

    // ------------------------------------------------------------------------- createOrderPayment

    @Test
    void cardCheckoutAllocatesTransportFirstAndStoresTheSession() {
        login(user(buyer, "PURCHASER"));
        Invoice goods = orderInvoice(InvoiceKind.GOODS, "1000", "1230", "0");
        Invoice transport = orderInvoice(InvoiceKind.TRANSPORT, "100", "123", "0");
        when(invoices.lockByOrderId(order)).thenReturn(List.of(goods, transport));
        when(payments.findByInvoiceIdIn(any())).thenReturn(List.of());
        when(orderPayments.findByOrderIdAndStatusIn(any(), any())).thenReturn(List.of());
        ArgumentCaptor<OrderPayment> op = ArgumentCaptor.forClass(OrderPayment.class);
        when(orderPayments.save(op.capture())).thenAnswer(inv -> inv.getArgument(0));
        when(payments.findByOrderPaymentId(any())).thenAnswer(inv -> saved);
        when(invoices.findById(goods.getId())).thenReturn(Optional.of(goods));
        when(invoices.findById(transport.getId())).thenReturn(Optional.of(transport));
        when(orderPayments.findById(any())).thenAnswer(inv -> Optional.of(op.getValue()));
        ArgumentCaptor<PaymentGateway.CheckoutRequest> request = ArgumentCaptor.forClass(PaymentGateway.CheckoutRequest.class);
        when(gateway.createCheckout(request.capture()))
                .thenReturn(new PaymentGateway.CheckoutSession("cs_1", "https://checkout/cs_1", "pi_1"));

        PaymentService.Created created = service.createOrderPayment(order.toString(), money("200"), "card", "ik-1", "b@x.pl");

        assertThat(created.replayed()).isFalse();
        OrderPayment p = created.payment();
        assertThat(p.getStatus()).isEqualTo(OrderPayment.PENDING);
        assertThat(p.isPartial()).isTrue();
        assertThat(p.getGateway()).isEqualTo("stripe");
        assertThat(p.getExpiresAt()).isEqualTo(NOW.plusSeconds(1800));
        assertThat(p.getStripeSessionId()).isEqualTo("cs_1");
        assertThat(p.getCheckoutUrl()).isEqualTo("https://checkout/cs_1");
        assertThat(p.getStripePaymentIntentId()).isEqualTo("pi_1");
        assertThat(p.getOrderNumber()).isEqualTo("ZAM-1");
        assertThat(saved).extracting(Payment::getInvoiceId).containsExactly(transport.getId(), goods.getId());
        assertThat(saved).extracting(Payment::getAmount).containsExactly(money("123"), money("77"));
        assertThat(saved).extracting(Payment::getMethod).containsOnly(Payment.Method.STRIPE);
        assertThat(request.getValue().lines()).extracting(PaymentGateway.CheckoutLine::name)
                .containsExactly("Transport — " + transport.getNumber(), "Towary — " + goods.getNumber());
    }

    @Test
    void fullBalanceCardRetrySupersedesTheBuyersPendingSessions() {
        login(user(buyer, "PURCHASER"));
        Invoice goods = orderInvoice(InvoiceKind.GOODS, "100", "123", "0");
        when(invoices.findByOrderNumber("ZAM-1")).thenReturn(List.of(goods));
        when(invoices.lockByOrderId(order)).thenReturn(List.of(goods));
        OrderPayment abandoned = orderPayment(OrderPayment.PENDING, "card");
        abandoned.setStripeSessionId("cs_old");
        abandoned.setGateway("stripe");
        OrderPayment othersTransfer = orderPayment(OrderPayment.PENDING, "transfer");
        Payment held = payment(goods.getId(), Payment.Method.STRIPE, Payment.Status.PENDING, "123", null);
        held.setOrderPaymentId(abandoned.getId());
        when(orderPayments.findByOrderIdAndStatusIn(order, List.of(OrderPayment.PENDING))).thenReturn(List.of(abandoned, othersTransfer));
        when(payments.findByOrderPaymentId(abandoned.getId())).thenReturn(List.of(held));
        when(payments.findByInvoiceIdIn(any())).thenReturn(List.of(held)); // already released by the supersede
        when(payments.findByOrderPaymentId(any())).thenAnswer(inv -> abandoned.getId().equals(inv.getArgument(0)) ? List.of(held) : saved);
        when(invoices.findById(goods.getId())).thenReturn(Optional.of(goods));
        when(gateway.createCheckout(any())).thenReturn(new PaymentGateway.CheckoutSession("cs_2", "u", null));
        ArgumentCaptor<OrderPayment> op = ArgumentCaptor.forClass(OrderPayment.class);
        when(orderPayments.save(op.capture())).thenAnswer(inv -> inv.getArgument(0));
        when(orderPayments.findById(any())).thenAnswer(inv -> Optional.of(op.getValue()));

        PaymentService.Created created = service.createOrderPayment("ZAM-1", money("123"), "p24", null, null);

        verify(gateway).expireCheckout("cs_old");
        assertThat(abandoned.getStatus()).isEqualTo(OrderPayment.CANCELLED);
        assertThat(abandoned.getFailureCode()).isEqualTo("SUPERSEDED");
        assertThat(held.getStatus()).isEqualTo(Payment.Status.CANCELLED);
        assertThat(othersTransfer.getStatus()).isEqualTo(OrderPayment.PENDING);
        assertThat(created.payment().isPartial()).isFalse();
        assertThat(created.payment().getPayerEmail()).isEmpty();
        assertThat(created.payment().getStripePaymentIntentId()).isNull();
        verify(events, never()).paymentFailed(any(), any(), any(), any(), any(), any());
    }

    @Test
    void transferCheckoutNeverCallsTheGateway() {
        login(user(buyer, "PURCHASER"));
        Invoice goods = orderInvoice(InvoiceKind.GOODS, "100", "123", "0");
        when(invoices.lockByOrderId(order)).thenReturn(List.of(goods));
        when(payments.findByInvoiceIdIn(any())).thenReturn(List.of());

        PaymentService.Created created = service.createOrderPayment(order.toString(), money("123"), "transfer", null, "b@x.pl");

        assertThat(created.payment().getGateway()).isEqualTo("none");
        assertThat(created.payment().getExpiresAt()).isNull();
        assertThat(saved).singleElement().extracting(Payment::getMethod).isEqualTo(Payment.Method.BANK_TRANSFER);
        verify(gateway, never()).createCheckout(any());
    }

    @Test
    void sameIdempotencyKeyReplaysTheExistingPayment() {
        login(user(buyer, "PURCHASER"));
        OrderPayment existing = orderPayment(OrderPayment.PENDING, "card");
        when(orderPayments.findByBuyerCompanyIdAndIdempotencyKey(buyer, "ik-1")).thenReturn(Optional.of(existing));

        PaymentService.Created created = service.createOrderPayment(order.toString(), money("1"), "card", "ik-1", null);

        assertThat(created).isEqualTo(new PaymentService.Created(existing, true));
        verifyNoInteractions(invoices);
    }

    @Test
    void gatewayFailureClosesThePaymentAsFailedAndRethrows() {
        login(user(buyer, "PURCHASER"));
        Invoice goods = orderInvoice(InvoiceKind.GOODS, "100", "123", "0");
        when(invoices.lockByOrderId(order)).thenReturn(List.of(goods));
        when(payments.findByInvoiceIdIn(any())).thenReturn(List.of());
        when(orderPayments.findByOrderIdAndStatusIn(any(), any())).thenReturn(List.of());
        ArgumentCaptor<OrderPayment> op = ArgumentCaptor.forClass(OrderPayment.class);
        when(orderPayments.save(op.capture())).thenAnswer(inv -> inv.getArgument(0));
        when(orderPayments.findById(any())).thenAnswer(inv -> Optional.of(op.getValue()));
        when(payments.findByOrderPaymentId(any())).thenAnswer(inv -> saved);
        when(invoices.findById(goods.getId())).thenReturn(Optional.of(goods));
        when(gateway.createCheckout(any())).thenThrow(BillingErrors.gateway("Stripe: down"));

        assertThatThrownBy(() -> service.createOrderPayment(order.toString(), money("123"), "card", null, null))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.getCode()).isEqualTo(BillingErrors.PAYMENT_GATEWAY_ERROR));
        assertThat(op.getValue().getStatus()).isEqualTo(OrderPayment.FAILED);
        assertThat(op.getValue().getFailureCode()).isEqualTo("GATEWAY_ERROR");
        assertThat(saved).singleElement().extracting(Payment::getStatus).isEqualTo(Payment.Status.FAILED);
    }

    @Test
    void amountBeyondWhatIsNotHeldByOpenSessionsIs422() {
        login(user(buyer, "PURCHASER"));
        Invoice goods = orderInvoice(InvoiceKind.GOODS, "100", "123", "0");
        when(invoices.lockByOrderId(order)).thenReturn(List.of(goods));
        Payment held = payment(goods.getId(), Payment.Method.STRIPE, Payment.Status.PROCESSING, "100", null);
        Payment transferHeld = payment(goods.getId(), Payment.Method.BANK_TRANSFER, Payment.Status.PENDING, "23", null);
        when(payments.findByInvoiceIdIn(any())).thenReturn(List.of(held, transferHeld));

        assertThatThrownBy(() -> service.createOrderPayment(order.toString(), money("50"), "card", null, null))
                .isInstanceOfSatisfying(ValidationException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(BillingErrors.PAYMENT_AMOUNT_EXCEEDS_BALANCE);
                    assertThat(e.getDetail()).isEqualTo("23.00");
                });
        assertThatThrownBy(() -> service.createOrderPayment(order.toString(), money("0"), "transfer", null, null))
                .isInstanceOf(ValidationException.class);
        verify(orderPayments, never()).save(any());
    }

    @Test
    void orderWithNothingToPayOrNotTheBuyersIsRejected() {
        login(user(buyer, "PURCHASER"));
        Invoice paid = orderInvoice(InvoiceKind.GOODS, "100", "123", "123");
        paid.setStatus(InvoiceStatus.PAID);
        when(invoices.lockByOrderId(order)).thenReturn(List.of(paid));
        assertThatThrownBy(() -> service.createOrderPayment(order.toString(), money("1"), "card", null, null))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(BillingErrors.INVOICE_NOT_PAYABLE));

        Invoice foreign = orderInvoice(InvoiceKind.GOODS, "100", "123", "0");
        foreign.setBuyerCompanyId(UUID.randomUUID());
        UUID otherOrder = UUID.randomUUID();
        when(invoices.lockByOrderId(otherOrder)).thenReturn(List.of(foreign));
        assertThatThrownBy(() -> service.createOrderPayment(otherOrder.toString(), money("1"), "card", null, null))
                .isInstanceOf(NotFoundException.class);

        when(invoices.findByOrderNumber("ZAM-404")).thenReturn(List.of());
        assertThatThrownBy(() -> service.createOrderPayment("ZAM-404", money("1"), "card", null, null))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void getIsScopedToTheBuyerAndInvoiceNumberPrefersGoods() {
        login(user(buyer, "PURCHASER"));
        OrderPayment mine = orderPayment(OrderPayment.PENDING, "card");
        OrderPayment foreign = orderPayment(OrderPayment.PENDING, "card");
        foreign.setBuyerCompanyId(UUID.randomUUID());
        when(orderPayments.findById(mine.getId())).thenReturn(Optional.of(mine));
        when(orderPayments.findById(foreign.getId())).thenReturn(Optional.of(foreign));
        assertThat(service.get(mine.getId())).isSameAs(mine);
        assertThatThrownBy(() -> service.get(foreign.getId())).isInstanceOf(NotFoundException.class);

        Invoice goods = orderInvoice(InvoiceKind.GOODS, "100", "123", "0");
        Invoice transport = orderInvoice(InvoiceKind.TRANSPORT, "10", "12.3", "0");
        when(payments.findByOrderPaymentId(mine.getId())).thenReturn(List.of(
                payment(transport.getId(), Payment.Method.STRIPE, Payment.Status.PENDING, "12.3", null),
                payment(goods.getId(), Payment.Method.STRIPE, Payment.Status.PENDING, "1", null)));
        when(invoices.findAllById(any())).thenReturn(List.of(transport, goods));
        assertThat(service.invoiceNumberOf(mine)).isEqualTo(goods.getNumber());

        when(payments.findByOrderPaymentId(foreign.getId())).thenReturn(List.of());
        when(invoices.findAllById(List.of())).thenReturn(List.of());
        when(invoices.findByOrderIdAndKind(order, InvoiceKind.GOODS)).thenReturn(Optional.empty());
        assertThat(service.invoiceNumberOf(foreign)).isEmpty();
        assertThat(service.partsOf(mine)).hasSize(2);
    }

    // ------------------------------------------------------------------------- gateway outcomes

    @Test
    void simulateIsOnlyAvailableWithTheFakeGateway() {
        when(gateway.supportsSimulation()).thenReturn(false);

        assertThatThrownBy(() -> service.simulate(UUID.randomUUID(), "success", null))
                .isInstanceOfSatisfying(DomainException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(BillingErrors.SIMULATION_DISABLED);
                    assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                });
    }

    @Test
    void simulatedSuccessSettlesTheInvoicesAndCompletesThePaidOrder() {
        login(user(buyer, "PURCHASER"));
        when(gateway.supportsSimulation()).thenReturn(true);
        Invoice goods = orderInvoice(InvoiceKind.GOODS, "100", "123", "0");
        OrderPayment op = orderPayment(OrderPayment.PENDING, "card");
        op.setStripePaymentIntentId("pi_fake_1");
        Payment part = payment(goods.getId(), Payment.Method.STRIPE, Payment.Status.PENDING, "123", null);
        part.setOrderPaymentId(op.getId());
        when(orderPayments.findById(op.getId())).thenReturn(Optional.of(op));
        when(invoices.lockByOrderId(order)).thenReturn(List.of(goods));
        when(payments.findByOrderPaymentId(op.getId())).thenReturn(List.of(part));
        when(invoices.findByOrderIdOrderByKindAsc(order)).thenReturn(List.of(goods));

        OrderPayment out = service.simulate(op.getId(), "success", null);

        assertThat(out.getStatus()).isEqualTo(OrderPayment.SUCCEEDED);
        assertThat(out.getCardLast4()).isEqualTo("4242");
        assertThat(out.getCompletedAt()).isEqualTo(NOW);
        assertThat(part.getStatus()).isEqualTo(Payment.Status.SUCCEEDED);
        assertThat(part.getStripePaymentIntentId()).isEqualTo("pi_fake_1");
        assertThat(goods.getStatus()).isEqualTo(InvoiceStatus.PAID);
        assertThat(goods.getPaid()).isEqualTo(money("123"));
        verify(events).paymentReceived(goods, part);
        verify(events).orderPaymentCompleted(order, "ZAM-1", seller, buyer, money("123"), NOW);

        service.succeeded(op, "pi_other", "1111"); // idempotent
        assertThat(op.getCardLast4()).isEqualTo("4242");
    }

    @Test
    void simulatedDeclineAndCancelCloseThePaymentAndPublishPaymentFailed() {
        login(user(buyer, "PURCHASER"));
        when(gateway.supportsSimulation()).thenReturn(true);
        OrderPayment declined = orderPayment(OrderPayment.PENDING, "card");
        OrderPayment cancelled = orderPayment(OrderPayment.PROCESSING, "card");
        UUID invoiceId = UUID.randomUUID();
        Payment part = payment(invoiceId, Payment.Method.STRIPE, Payment.Status.PENDING, "10", null);
        when(orderPayments.findById(declined.getId())).thenReturn(Optional.of(declined));
        when(orderPayments.findById(cancelled.getId())).thenReturn(Optional.of(cancelled));
        when(payments.findByOrderPaymentId(declined.getId())).thenReturn(List.of(part));
        when(payments.findByOrderPaymentId(cancelled.getId())).thenReturn(List.of());

        service.simulate(declined.getId(), "failed", null);
        service.simulate(cancelled.getId(), "cancel", null);

        assertThat(declined.getStatus()).isEqualTo(OrderPayment.FAILED);
        assertThat(part.getStatus()).isEqualTo(Payment.Status.FAILED);
        assertThat(part.getFailureCode()).isEqualTo("CARD_DECLINED");
        verify(events).paymentFailed(order, "ZAM-1", buyer, invoiceId, declined.getId(), "CARD_DECLINED");
        assertThat(cancelled.getStatus()).isEqualTo(OrderPayment.CANCELLED);
        verify(events).paymentFailed(order, "ZAM-1", buyer, null, cancelled.getId(), "CANCELLED");

        service.failed(declined, "EXPIRED", OrderPayment.CANCELLED); // closed → ignored
        assertThat(declined.getStatus()).isEqualTo(OrderPayment.FAILED);
    }

    @Test
    void latePaymentOnACancelledInvoiceIsRefundedAtOnce() {
        Invoice cancelled = orderInvoice(InvoiceKind.GOODS, "100", "123", "0");
        cancelled.setStatus(InvoiceStatus.CANCELLED);
        OrderPayment op = orderPayment(OrderPayment.PROCESSING, "card");
        Payment part = payment(cancelled.getId(), Payment.Method.STRIPE, Payment.Status.PROCESSING, "123", null);
        when(invoices.lockByOrderId(order)).thenReturn(List.of(cancelled));
        when(payments.findByOrderPaymentId(op.getId())).thenReturn(List.of(part));

        service.succeeded(op, "pi_9", null);

        assertThat(part.getStatus()).isEqualTo(Payment.Status.SUCCEEDED);
        assertThat(part.getBookedAt()).isEqualTo(NOW);
        assertThat(part.getStripePaymentIntentId()).isEqualTo("pi_9");
        verify(refunds).refundLatePayment(cancelled, part, money("123"));
        verify(events, never()).paymentReceived(any(), any());
        verify(events, never()).orderPaymentCompleted(any(), any(), any(), any(), any(), any());
    }

    @Test
    void overpaymentBooksWhatFitsAndRefundsTheExcess() {
        Invoice goods = orderInvoice(InvoiceKind.GOODS, "100", "123", "23"); // balance 100
        goods.setStatus(InvoiceStatus.PARTIALLY_PAID);
        OrderPayment op = orderPayment(OrderPayment.PENDING, "card");
        Payment part = payment(goods.getId(), Payment.Method.STRIPE, Payment.Status.PENDING, "150", null);
        part.setOrderPaymentId(op.getId());
        Payment alreadySettled = payment(goods.getId(), Payment.Method.STRIPE, Payment.Status.SUCCEEDED, "23", NOW);
        when(invoices.lockByOrderId(order)).thenReturn(List.of(goods));
        when(payments.findByOrderPaymentId(op.getId())).thenReturn(List.of(alreadySettled, part));
        when(invoices.findByOrderIdOrderByKindAsc(order)).thenReturn(List.of(goods));

        service.succeeded(op, null, null);

        Payment fitting = saved.getFirst();
        assertThat(fitting.getAmount()).isEqualTo(money("100"));
        assertThat(fitting.getStatus()).isEqualTo(Payment.Status.SUCCEEDED);
        assertThat(fitting.getOrderPaymentId()).isEqualTo(op.getId());
        assertThat(goods.getStatus()).isEqualTo(InvoiceStatus.PAID);
        assertThat(part.getAmount()).isEqualTo(money("50"));
        verify(refunds).refundLatePayment(goods, part, money("50"));
        verify(events).orderPaymentCompleted(eq(order), any(), eq(seller), eq(buyer), eq(money("123")), eq(NOW));
    }

    @Test
    void processingMovesOnlyPendingPayments() {
        OrderPayment op = orderPayment(OrderPayment.PENDING, "p24");
        Payment pending = payment(UUID.randomUUID(), Payment.Method.STRIPE, Payment.Status.PENDING, "10", null);
        Payment failed = payment(UUID.randomUUID(), Payment.Method.STRIPE, Payment.Status.FAILED, "10", null);
        when(payments.findByOrderPaymentId(op.getId())).thenReturn(List.of(pending, failed));

        service.processing(op, "pi_p24");

        assertThat(op.getStatus()).isEqualTo(OrderPayment.PROCESSING);
        assertThat(op.getStripePaymentIntentId()).isEqualTo("pi_p24");
        assertThat(pending.getStatus()).isEqualTo(Payment.Status.PROCESSING);
        assertThat(failed.getStatus()).isEqualTo(Payment.Status.FAILED);

        OrderPayment done = orderPayment(OrderPayment.SUCCEEDED, "card");
        service.processing(done, "pi_x");
        assertThat(done.getStatus()).isEqualTo(OrderPayment.SUCCEEDED);
        assertThat(done.getStripePaymentIntentId()).isNull();
    }

    @Test
    void expireStaleCancelsOverdueSessionsAndExpiresOnlyThisGatewaysOnes() {
        OrderPayment stripe = orderPayment(OrderPayment.PENDING, "card");
        stripe.setGateway("stripe");
        stripe.setStripeSessionId("cs_1");
        OrderPayment fake = orderPayment(OrderPayment.PROCESSING, "card");
        fake.setGateway("fake");
        fake.setStripeSessionId("cs_fake_1");
        when(orderPayments.findExpired(NOW)).thenReturn(List.of(stripe, fake));
        when(payments.findByOrderPaymentId(any())).thenReturn(List.of());

        assertThat(service.expireStale()).isEqualTo(2);

        verify(gateway).expireCheckout("cs_1");
        verify(gateway, never()).expireCheckout("cs_fake_1");
        assertThat(stripe.getStatus()).isEqualTo(OrderPayment.CANCELLED);
        assertThat(fake.getFailureCode()).isEqualTo("EXPIRED");
        verify(events).paymentFailed(order, "ZAM-1", buyer, null, stripe.getId(), "EXPIRED");
    }

    // ------------------------------------------------------------------------- bank transfer

    @Test
    void sellerFinanceRegistersATransferOnItsGoodsInvoice() {
        CurrentUser sales = login(user(seller, "SALES_MANAGER"));
        Invoice goods = orderInvoice(InvoiceKind.GOODS, "100", "123", "0");
        when(lookup.require("FV/1")).thenReturn(goods);
        when(payments.findByInvoiceIdAndBankReference(goods.getId(), "REF-9")).thenReturn(Optional.empty());
        when(invoices.lockByOrderId(order)).thenReturn(List.of(goods));
        when(invoices.findByOrderIdOrderByKindAsc(order)).thenReturn(List.of(goods));

        Payment p = service.registerTransfer("FV/1", money("123"), "2026-03-16", " REF-9 ");

        assertThat(p.getMethod()).isEqualTo(Payment.Method.BANK_TRANSFER);
        assertThat(p.getChannel()).isEqualTo("transfer");
        assertThat(p.getBankReference()).isEqualTo("REF-9");
        assertThat(p.getRegisteredBy()).isEqualTo(sales.userId());
        assertThat(p.getStatus()).isEqualTo(Payment.Status.SUCCEEDED);
        assertThat(p.getBookedAt()).isEqualTo(Instant.parse("2026-03-16T11:00:00Z")); // noon in Warsaw
        assertThat(goods.getStatus()).isEqualTo(InvoiceStatus.PAID);
        verify(events).orderPaymentCompleted(order, "ZAM-1", seller, buyer, money("123"), NOW);
    }

    @Test
    void platformOfficerRegistersATransportTransferWithAnIsoDateTime() {
        login(user(UUID.randomUUID(), "FINANCE_OFFICER"));
        Invoice transport = orderInvoice(InvoiceKind.TRANSPORT, "100", "123", "0");
        transport.setIssuerCompanyId(PLATFORM);
        when(lookup.require("FV/T/1")).thenReturn(transport);
        when(payments.findByInvoiceIdAndBankReference(any(), anyString())).thenReturn(Optional.empty());
        when(invoices.lockByOrderId(order)).thenReturn(List.of());
        when(invoices.findByOrderIdOrderByKindAsc(order)).thenReturn(List.of(transport));

        Payment zulu = service.registerTransfer("FV/T/1", money("23"), "2026-03-16T08:15:00Z", "A");
        Payment offset = service.registerTransfer("FV/T/1", money("50"), "2026-03-16T10:15:00+02:00", "B");

        assertThat(zulu.getBookedAt()).isEqualTo(Instant.parse("2026-03-16T08:15:00Z"));
        assertThat(offset.getBookedAt()).isEqualTo(Instant.parse("2026-03-16T08:15:00Z"));
        assertThat(transport.getStatus()).isEqualTo(InvoiceStatus.PARTIALLY_PAID);
        assertThat(transport.getPaid()).isEqualTo(money("73"));
        assertThatThrownBy(() -> service.registerTransfer("FV/T/1", money("1"), "16.03.2026", "C"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void buyerAndWrongRolesCannotRegisterATransfer() {
        Invoice goods = orderInvoice(InvoiceKind.GOODS, "100", "123", "0");
        when(lookup.require("FV/1")).thenReturn(goods);

        login(user(buyer, "COMPANY_ADMIN"));
        assertThatThrownBy(() -> service.registerTransfer("FV/1", money("1"), "2026-03-16", "R"))
                .isInstanceOf(ForbiddenException.class);
        login(user(seller, "WAREHOUSE"));
        assertThatThrownBy(() -> service.registerTransfer("FV/1", money("1"), "2026-03-16", "R"))
                .isInstanceOf(ForbiddenException.class);
        login(user(UUID.randomUUID(), "FINANCE_OFFICER")); // platform does not book GOODS money
        assertThatThrownBy(() -> service.registerTransfer("FV/1", money("1"), "2026-03-16", "R"))
                .isInstanceOf(ForbiddenException.class);
        verify(payments, never()).save(any());
    }

    @Test
    void duplicateBankReferenceReturnsTheSamePaymentOrConflicts() {
        login(user(seller, "COMPANY_FINANCE"));
        Invoice goods = orderInvoice(InvoiceKind.GOODS, "100", "123", "0");
        when(lookup.require("FV/1")).thenReturn(goods);
        Payment existing = payment(goods.getId(), Payment.Method.BANK_TRANSFER, Payment.Status.SUCCEEDED, "50", NOW);
        when(payments.findByInvoiceIdAndBankReference(goods.getId(), "REF-1")).thenReturn(Optional.of(existing));

        assertThat(service.registerTransfer("FV/1", money("50"), "2026-03-16", "REF-1")).isSameAs(existing);
        assertThatThrownBy(() -> service.registerTransfer("FV/1", money("60"), "2026-03-16", "REF-1"))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(BillingErrors.PAYMENT_DUPLICATE_REFERENCE));
        verify(payments, never()).save(any());
    }

    @Test
    void bookTransferRejectsClosedInvoicesAndAmountsOverTheBalance() {
        Invoice paid = orderInvoice(InvoiceKind.GOODS, "100", "123", "123");
        paid.setStatus(InvoiceStatus.PAID);
        assertThatThrownBy(() -> service.bookTransfer(paid, money("1"), NOW, "R", null))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(BillingErrors.INVOICE_NOT_PAYABLE));

        Invoice open = orderInvoice(InvoiceKind.GOODS, "100", "123", "100");
        open.setStatus(InvoiceStatus.PARTIALLY_PAID);
        for (String bad : new String[] {"23.01", "0", "-1"}) {
            assertThatThrownBy(() -> service.bookTransfer(open, money(bad), NOW, "R", null))
                    .isInstanceOfSatisfying(ValidationException.class, e -> {
                        assertThat(e.getCode()).isEqualTo(BillingErrors.PAYMENT_AMOUNT_EXCEEDS_BALANCE);
                        assertThat(e.getDetail()).isEqualTo("23.00");
                    });
        }
        verify(payments, never()).save(any());
    }

    // ------------------------------------------------------------------------- webhook lookups

    @Test
    void findForGatewayTriesPaymentIdThenSessionThenIntent() {
        OrderPayment op = orderPayment(OrderPayment.PENDING, "card");
        when(orderPayments.findById(op.getId())).thenReturn(Optional.of(op));
        when(orderPayments.findFirstByStripeSessionId("cs_1")).thenReturn(Optional.of(op));
        when(orderPayments.findFirstByStripePaymentIntentId("pi_1")).thenReturn(Optional.of(op));
        when(orderPayments.findFirstByStripeSessionId("cs_none")).thenReturn(Optional.empty());

        assertThat(service.findForGateway(op.getId().toString(), null, null)).contains(op);
        assertThat(service.findForGateway("not-a-uuid", "cs_1", null)).contains(op);
        assertThat(service.findForGateway(null, "cs_none", "pi_1")).contains(op);
        assertThat(service.findForGateway(null, null, null)).isEmpty();
        verify(orderPayments, never()).findFirstByStripePaymentIntentId(eq("cs_1"));
    }

    // ------------------------------------------------------------------------- helpers

    private Invoice orderInvoice(InvoiceKind kind, String net, String gross, String paid) {
        Invoice i = invoice(kind, InvoiceStatus.ISSUED, net, gross, paid, NOW.minusSeconds(86400));
        i.setOrderId(order);
        i.setOrderNumber("ZAM-1");
        i.setBuyerCompanyId(buyer);
        i.setIssuerCompanyId(kind == InvoiceKind.GOODS ? seller : PLATFORM);
        i.setSellerName("Stalex");
        return i;
    }

    private OrderPayment orderPayment(String status, String method) {
        OrderPayment op = new OrderPayment();
        op.setId(UUID.randomUUID());
        op.setOrderId(order);
        op.setOrderNumber("ZAM-1");
        op.setBuyerCompanyId(buyer);
        op.setStatus(status);
        op.setMethod(method);
        op.setAmount(BigDecimal.TEN);
        op.setGateway("stripe");
        return op;
    }
}
