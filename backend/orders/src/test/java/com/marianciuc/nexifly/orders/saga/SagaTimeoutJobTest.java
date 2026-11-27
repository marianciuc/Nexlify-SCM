package com.marianciuc.nexifly.orders.saga;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import com.marianciuc.nexifly.commons.observability.SagaMetrics;
import com.marianciuc.nexifly.orders.config.OrdersProperties;
import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.SagaStep;
import com.marianciuc.nexifly.orders.domain.entity.DisputeEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderSagaEn;
import com.marianciuc.nexifly.orders.repository.DisputeRepository;
import com.marianciuc.nexifly.orders.repository.OrderRepository;
import com.marianciuc.nexifly.orders.repository.OrderSagaRepository;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * T-ORD-05 (unit, clock fixed): the timeout action of every saga step of note 08 §5.1 — retries with the attempt
 * limit, cancellations with compensations (F2, F5), alerts that leave the FSM untouched (F3, physical world) and the
 * COMPENSATING re-send. Collaborators are mocks; the transaction template runs callbacks inline.
 */
class SagaTimeoutJobTest {

    static final Instant NOW = Instant.parse("2026-11-27T10:00:00Z");

    final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    final OrdersProperties props = new OrdersProperties(0, null, null, null, null, null, null, 0, null, null, null,
            null, null, null, null, false, null);

    OrderSagaRepository sagas;
    OrderRepository orders;
    DisputeRepository disputes;
    OrderSagaOrchestrator orchestrator;
    RiskReviewTimeouts riskReviews;
    SagaMessages messages;
    SimpleMeterRegistry registry;
    SagaTimeoutJob job;

    final Map<UUID, OrderSagaEn> sagaStore = new HashMap<>();
    final Map<UUID, OrderEn> orderStore = new HashMap<>();
    final List<UUID> due = new ArrayList<>();

    /** Runs callbacks inline, as a real template would inside one transaction. */
    static final class InlineTx extends TransactionTemplate {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            TransactionStatus status = new SimpleTransactionStatus();
            return action.doInTransaction(status);
        }
    }

    @BeforeEach
    void setUp() {
        sagas = mock(OrderSagaRepository.class);
        orders = mock(OrderRepository.class);
        disputes = mock(DisputeRepository.class);
        orchestrator = mock(OrderSagaOrchestrator.class);
        riskReviews = mock(RiskReviewTimeouts.class);
        messages = mock(SagaMessages.class);
        registry = new SimpleMeterRegistry();

        when(sagas.lockDue(eq(NOW), anyInt())).thenAnswer(i -> List.copyOf(due));
        when(sagas.findById(any())).thenAnswer(i -> Optional.ofNullable(sagaStore.get(i.<UUID>getArgument(0))));
        when(orders.findById(any())).thenAnswer(i -> Optional.ofNullable(orderStore.get(i.<UUID>getArgument(0))));
        when(disputes.findByOrderId(any())).thenReturn(Optional.empty());

        job = new SagaTimeoutJob(sagas, orders, disputes, orchestrator, riskReviews, messages, props, new InlineTx(),
                clock, new SagaMetrics(registry));
    }

    OrderEn order(OrderStatus status) {
        OrderEn o = SagaTestOrders.order(status, NOW);
        orderStore.put(o.getId(), o);
        return o;
    }

    OrderSagaEn dueSaga(OrderEn o, SagaStep step, int attempts, String... pending) {
        OrderSagaEn s = OrderSagaEn.start(o.getId(), step, NOW.minusSeconds(1), NOW.minusSeconds(600));
        s.setAttempts(attempts);
        s.setPending(new LinkedHashSet<>(List.of(pending)));
        sagaStore.put(o.getId(), s);
        due.add(o.getId());
        return s;
    }

    double timeouts(SagaStep step) {
        return registry.find("saga.timeouts").tag("step", step.name()).counters().stream()
                .mapToDouble(c -> c.count()).sum();
    }

    // ------------------------------------------------------------------------------------------- scheduling

    @Test
    void disabledJobDoesNothing() {
        ReflectionTestUtils.setField(job, "enabled", false);
        dueSaga(order(OrderStatus.SUBMITTED), SagaStep.RESERVING, 0);
        job.run();
        verifyNoInteractions(sagas, messages);
    }

    @Test
    void scheduledRunHandlesDueSagas() {
        OrderSagaEn s = dueSaga(order(OrderStatus.SUBMITTED), SagaStep.RESERVING, 0);
        job.run();
        assertThat(s.getAttempts()).isEqualTo(1);
        due.clear();
        job.run(); // nothing due → nothing handled
        verify(messages).reserveStock(any());
    }

    @Test
    void nullBatchFromTheTemplateIsTreatedAsEmpty() {
        TransactionTemplate nullTx = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return null;
            }
        };
        SagaTimeoutJob j = new SagaTimeoutJob(sagas, orders, disputes, orchestrator, riskReviews, messages, props,
                nullTx, clock, new SagaMetrics(registry));
        assertThat(j.runOnce()).isZero();
    }

    @Test
    @DisplayName("a failing saga does not block the batch")
    void failureIsIsolatedPerSaga() {
        OrderEn broken = order(OrderStatus.AWAITING_PAYMENT);
        dueSaga(broken, SagaStep.AWAITING_PAYMENT, 0);
        OrderSagaEn ok = dueSaga(order(OrderStatus.SUBMITTED), SagaStep.RESERVING, 0);
        doThrow(new IllegalStateException("boom")).when(orchestrator)
                .cancel(eq(broken), anyString(), anyString(), anyString(), anyString(), anyString(), anyBoolean());

        assertThat(job.runOnce()).isEqualTo(1);
        assertThat(ok.getAttempts()).isEqualTo(1);
    }

    @Test
    @DisplayName("missing saga/order, no deadline or a deadline moved into the future → skipped, no metric")
    void staleCandidatesAreSkipped() {
        due.add(UUID.randomUUID()); // neither saga nor order
        OrderEn noSaga = order(OrderStatus.SUBMITTED);
        due.add(noSaga.getId());
        OrderEn noOrder = order(OrderStatus.SUBMITTED);
        dueSaga(noOrder, SagaStep.RESERVING, 0);
        orderStore.remove(noOrder.getId());
        OrderSagaEn noDeadline = dueSaga(order(OrderStatus.SUBMITTED), SagaStep.RESERVING, 0);
        noDeadline.setDeadlineAt(null);
        OrderSagaEn future = dueSaga(order(OrderStatus.SUBMITTED), SagaStep.RESERVING, 0);
        future.setDeadlineAt(NOW.plusSeconds(5));

        assertThat(job.runOnce()).isEqualTo(5);

        assertThat(future.getAttempts()).isZero();
        assertThat(timeouts(SagaStep.RESERVING)).isZero();
        verifyNoInteractions(messages, orchestrator);
    }

    // ------------------------------------------------------------------------------------------- per step

    @Test
    @DisplayName("T-ORD-12: RISK_REVIEW deadline → auto reject")
    void riskReviewTimesOut() {
        OrderEn o = order(OrderStatus.DRAFT);
        dueSaga(o, SagaStep.RISK_REVIEW, 0);
        job.runOnce();
        verify(riskReviews).autoReject(o);
        assertThat(timeouts(SagaStep.RISK_REVIEW)).isEqualTo(1.0);
    }

    @Test
    @DisplayName("F2 / IT-SAGA-03: RESERVING retries ReserveStock while attempts < 3 (+5 min)")
    void reservingRetries() {
        OrderEn o = order(OrderStatus.SUBMITTED);
        OrderSagaEn s = dueSaga(o, SagaStep.RESERVING, 2);
        job.runOnce();
        assertThat(s.getAttempts()).isEqualTo(3);
        assertThat(s.getDeadlineAt()).isEqualTo(NOW.plus(Duration.ofMinutes(5)));
        assertThat(s.getUpdatedAt()).isEqualTo(NOW);
        verify(messages).reserveStock(o);
        verify(orchestrator, never()).cancel(any(), any(), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    @DisplayName("F2 / IT-SAGA-03: RESERVING after 3 attempts → cancel RESERVATION_TIMEOUT with ReleaseReservation")
    void reservingGivesUp() {
        OrderEn o = order(OrderStatus.SUBMITTED);
        dueSaga(o, SagaStep.RESERVING, 3);
        job.runOnce();
        verify(orchestrator).cancel(o, "RESERVATION_TIMEOUT", "Brak odpowiedzi magazynu", "SYSTEM", "SYSTEM",
                "Rezerwacja nie powiodła się", true);
        verify(messages, never()).reserveStock(any());
    }

    @Test
    void reservingForAnOrderThatMovedOnClearsTheDeadline() {
        OrderSagaEn s = dueSaga(order(OrderStatus.RESERVED), SagaStep.RESERVING, 0);
        job.runOnce();
        assertThat(s.getDeadlineAt()).isNull();
        verifyNoInteractions(messages, orchestrator);
    }

    @Test
    @DisplayName("F3 / IT-SAGA-04: INVOICING re-sends IssueInvoices with the expected kinds")
    void invoicingRetries() {
        OrderEn o = order(OrderStatus.RESERVED);
        OrderSagaEn s = dueSaga(o, SagaStep.INVOICING, 0);
        s.setExpectedInvoiceKinds("GOODS");
        job.runOnce();
        assertThat(s.getAttempts()).isEqualTo(1);
        assertThat(s.getDeadlineAt()).isEqualTo(NOW.plus(Duration.ofMinutes(5)));
        verify(messages).issueInvoices(o, new LinkedHashSet<>(List.of("GOODS")));
    }

    @Test
    @DisplayName("F3: INVOICING after 3 attempts → alert, step kept, no deadline (manual handling)")
    void invoicingAlerts() {
        OrderEn o = order(OrderStatus.RESERVED);
        OrderSagaEn s = dueSaga(o, SagaStep.INVOICING, 3);
        job.runOnce();
        assertThat(s.getStep()).isEqualTo(SagaStep.INVOICING);
        assertThat(s.getDeadlineAt()).isNull();
        assertThat(o.getStatus()).isEqualTo(OrderStatus.RESERVED);
        verifyNoInteractions(messages);
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = {"AWAITING_PAYMENT", "PAYMENT_FAILED"})
    @DisplayName("F5 / IT-SAGA-06: AWAITING_PAYMENT deadline → cancel PAYMENT_TIMEOUT with compensations")
    void paymentTimeoutCancels(OrderStatus unpaid) {
        OrderEn o = order(unpaid);
        dueSaga(o, SagaStep.AWAITING_PAYMENT, 0);
        job.runOnce();
        verify(orchestrator).cancel(o, "PAYMENT_TIMEOUT", "Upłynął termin płatności", "SYSTEM", "SYSTEM",
                "Upłynął termin płatności", true);
        assertThat(timeouts(SagaStep.AWAITING_PAYMENT)).isEqualTo(1.0);
    }

    @Test
    void paymentTimeoutAfterPaymentOnlyClearsTheDeadline() {
        OrderSagaEn s = dueSaga(order(OrderStatus.PAID), SagaStep.AWAITING_PAYMENT, 0);
        job.runOnce();
        assertThat(s.getDeadlineAt()).isNull();
        verifyNoInteractions(orchestrator);
    }

    @ParameterizedTest
    @EnumSource(value = SagaStep.class, names = {"FULFILLING", "IN_DELIVERY", "DISPUTED", "DONE"})
    @DisplayName("FULFILLING / IN_DELIVERY alert only, DISPUTED / DONE have no timeout action")
    void alertOnlySteps(SagaStep step) {
        OrderEn o = order(OrderStatus.IN_PROCESSING);
        OrderSagaEn s = dueSaga(o, step, 0);
        job.runOnce();
        assertThat(s.getStep()).isEqualTo(step);
        assertThat(s.getDeadlineAt()).isNull();
        assertThat(o.getStatus()).isEqualTo(OrderStatus.IN_PROCESSING);
        verifyNoInteractions(messages, orchestrator);
    }

    @Test
    @DisplayName("T12 by timeout: CLOSING after 72 h without an open dispute → complete")
    void closingCompletes() {
        OrderEn o = order(OrderStatus.DELIVERED);
        dueSaga(o, SagaStep.CLOSING, 0);
        job.runOnce();
        verify(orchestrator).complete(o, "SYSTEM", "Automatyczne zamknięcie (72 h)");
    }

    @Test
    void closingWithResolvedDisputeStillCompletes() {
        OrderEn o = order(OrderStatus.DELIVERED);
        DisputeEn resolved = new DisputeEn();
        resolved.setStatus("RESOLVED");
        when(disputes.findByOrderId(o.getId())).thenReturn(Optional.of(resolved));
        dueSaga(o, SagaStep.CLOSING, 0);
        job.runOnce();
        verify(orchestrator).complete(o, "SYSTEM", "Automatyczne zamknięcie (72 h)");
    }

    @Test
    void closingWithOpenDisputeOrOtherStatusDoesNotComplete() {
        OrderEn disputed = order(OrderStatus.DELIVERED);
        DisputeEn open = new DisputeEn();
        open.setStatus(DisputeEn.OPEN);
        when(disputes.findByOrderId(disputed.getId())).thenReturn(Optional.of(open));
        OrderSagaEn a = dueSaga(disputed, SagaStep.CLOSING, 0);
        OrderSagaEn b = dueSaga(order(OrderStatus.COMPLETED), SagaStep.CLOSING, 0);

        job.runOnce();

        assertThat(a.getDeadlineAt()).isNull();
        assertThat(b.getDeadlineAt()).isNull();
        verifyNoInteractions(orchestrator);
    }

    @Test
    @DisplayName("COMPENSATING first timeout re-sends every pending compensation with the cancel reason")
    void compensatingResends() {
        OrderEn o = order(OrderStatus.CANCELLED); // cancel reason BUYER
        o.setPaidGross(new BigDecimal("50.00"));
        OrderSagaEn s = dueSaga(o, SagaStep.COMPENSATING, 0, "RELEASE", "INVOICES", "REFUND", "SHIPMENTS", "LEGACY");

        job.runOnce();

        assertThat(s.getAttempts()).isEqualTo(1);
        assertThat(s.getDeadlineAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
        verify(messages).releaseReservation(o, "BUYER");
        verify(messages).cancelInvoices(o, "BUYER");
        verify(messages).refundPayment(o, new BigDecimal("50.00"), "BUYER");
        verify(messages).cancelShipments(o, "BUYER");
    }

    @Test
    void compensatingWithoutCancelReasonUsesDefault() {
        OrderEn o = order(OrderStatus.CANCELLED);
        o.setCancelReason(null);
        dueSaga(o, SagaStep.COMPENSATING, 0, "RELEASE");
        job.runOnce();
        verify(messages).releaseReservation(o, "ORDER_CANCELLED");
    }

    @Test
    @DisplayName("COMPENSATING second timeout → alert and saga DONE")
    void compensatingGivesUp() {
        OrderEn o = order(OrderStatus.CANCELLED);
        OrderSagaEn s = dueSaga(o, SagaStep.COMPENSATING, 1, "REFUND");
        job.runOnce();
        assertThat(s.getStep()).isEqualTo(SagaStep.DONE);
        assertThat(s.getDeadlineAt()).isNull();
        verifyNoInteractions(messages);
    }
}
