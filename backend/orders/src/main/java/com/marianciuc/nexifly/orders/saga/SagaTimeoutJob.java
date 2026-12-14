package com.marianciuc.nexifly.orders.saga;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.marianciuc.nexifly.commons.observability.SagaMetrics;
import com.marianciuc.nexifly.orders.config.OrdersProperties;
import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.SagaStep;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderSagaEn;
import com.marianciuc.nexifly.orders.saga.SagaMessages;
import com.marianciuc.nexifly.orders.repository.DisputeRepository;
import com.marianciuc.nexifly.orders.repository.OrderRepository;
import com.marianciuc.nexifly.orders.repository.OrderSagaRepository;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

/**
 * SagaTimeoutJob (vault note 08 §5.1, ADR-019): every 30 s under ShedLock, picks due sagas with
 * {@code FOR UPDATE SKIP LOCKED} and applies the timeout action of their step. Each saga is handled in its own
 * transaction so one failure does not block the batch.
 */
@Component
public class SagaTimeoutJob {

    private static final Logger log = LoggerFactory.getLogger(SagaTimeoutJob.class);
    private static final int BATCH = 50;

    private final OrderSagaRepository sagas;
    private final OrderRepository orders;
    private final DisputeRepository disputes;
    private final OrderSagaOrchestrator orchestrator;
    private final RiskReviewTimeouts riskReviews;
    private final SagaMessages messages;
    private final OrdersProperties props;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final SagaMetrics metrics;

    @Value("${nexlify.orders.timeout-job.enabled:true}")
    private boolean enabled = true;

    public SagaTimeoutJob(OrderSagaRepository sagas, OrderRepository orders, DisputeRepository disputes,
                          OrderSagaOrchestrator orchestrator, RiskReviewTimeouts riskReviews, SagaMessages messages,
                          OrdersProperties props, TransactionTemplate tx, Clock clock,
                          SagaMetrics metrics) {
        this.sagas = sagas;
        this.orders = orders;
        this.disputes = disputes;
        this.orchestrator = orchestrator;
        this.riskReviews = riskReviews;
        this.messages = messages;
        this.props = props;
        this.tx = tx;
        this.clock = clock;
        this.metrics = metrics;
    }

    @Scheduled(fixedDelayString = "${nexlify.orders.saga-timeout-job-delay:30s}", initialDelayString = "10s")
    @SchedulerLock(name = "orders-saga-timeouts", lockAtMostFor = "PT2M", lockAtLeastFor = "PT5S")
    public void run() {
        if (!enabled) {
            return;
        }
        int handled = runOnce();
        if (handled > 0) log.info("saga timeout job handled {} sagas", handled);
    }

    /** @return number of sagas whose timeout was handled */
    public int runOnce() {
        List<UUID> due = tx.execute(s -> sagas.lockDue(clock.instant(), BATCH));
        int count = 0;
        for (UUID orderId : due == null ? List.<UUID>of() : due) {
            try {
                tx.executeWithoutResult(s -> handle(orderId));
                count++;
            } catch (RuntimeException e) {
                log.error("saga timeout for order {} failed", orderId, e);
            }
        }
        return count;
    }

    private void handle(UUID orderId) {
        OrderSagaEn saga = sagas.findById(orderId).orElse(null);
        OrderEn order = orders.findById(orderId).orElse(null);
        Instant now = clock.instant();
        if (saga == null || order == null || saga.getDeadlineAt() == null || saga.getDeadlineAt().isAfter(now)) {
            return;
        }
        int max = props.maxCommandAttempts();
        // saga_timeouts_total{step} feeds alert A6 (note 20)
        metrics.timeout(String.valueOf(saga.getStep()));
        switch (saga.getStep()) {
            case RISK_REVIEW -> riskReviews.autoReject(order);
            case RESERVING -> {
                if (order.getStatus() != OrderStatus.SUBMITTED) {
                    saga.setDeadlineAt(null);
                } else if (saga.getAttempts() < max) {
                    saga.setAttempts(saga.getAttempts() + 1);
                    saga.setDeadlineAt(now.plus(props.reservationTimeout()));
                    messages.reserveStock(order);
                } else {
                    orchestrator.cancel(order, "RESERVATION_TIMEOUT", "Brak odpowiedzi magazynu", "SYSTEM", "SYSTEM",
                            "Rezerwacja nie powiodła się", true);
                }
            }
            case INVOICING -> {
                if (saga.getAttempts() < max) {
                    saga.setAttempts(saga.getAttempts() + 1);
                    saga.setDeadlineAt(now.plus(props.invoicingTimeout()));
                    messages.issueInvoices(order, saga.expectedKinds());
                } else {
                    log.error("ALERT saga INVOICING stuck for order {} (billing silent)", order.getOrderNumber());
                    saga.setDeadlineAt(null);
                }
            }
            case AWAITING_PAYMENT -> {
                if (order.getStatus().isAwaitingPayment()) {
                    orchestrator.cancel(order, "PAYMENT_TIMEOUT", "Upłynął termin płatności", "SYSTEM", "SYSTEM",
                            "Upłynął termin płatności", true);
                } else {
                    saga.setDeadlineAt(null);
                }
            }
            case FULFILLING, IN_DELIVERY -> {
                log.warn("ALERT order {} overdue in step {} (dispatcher)", order.getOrderNumber(), saga.getStep());
                saga.setDeadlineAt(null);
            }
            case CLOSING -> {
                boolean openDispute = disputes.findByOrderId(orderId).map(d -> d.isOpen()).orElse(false);
                if (order.getStatus() == OrderStatus.DELIVERED && !openDispute) {
                    orchestrator.complete(order, "SYSTEM", "Automatyczne zamknięcie (72 h)");
                } else {
                    saga.setDeadlineAt(null);
                }
            }
            case COMPENSATING -> {
                if (saga.getAttempts() < 1) {
                    saga.setAttempts(saga.getAttempts() + 1);
                    saga.setDeadlineAt(now.plus(props.compensationTimeout()));
                    String reason = order.getCancelReason() == null ? "ORDER_CANCELLED" : order.getCancelReason();
                    for (String c : saga.pending()) {
                        switch (c) {
                            case OrderSagaOrchestrator.COMP_RELEASE -> messages.releaseReservation(order, reason);
                            case OrderSagaOrchestrator.COMP_INVOICES -> messages.cancelInvoices(order, reason);
                            case OrderSagaOrchestrator.COMP_REFUND -> messages.refundPayment(order, order.getPaidGross(), reason);
                            case OrderSagaOrchestrator.COMP_SHIPMENTS -> messages.cancelShipments(order, reason);
                            default -> { }
                        }
                    }
                } else {
                    log.error("ALERT compensations {} unanswered for order {}", saga.getPendingCompensations(),
                            order.getOrderNumber());
                    saga.moveTo(SagaStep.DONE, null, now);
                }
            }
            case DISPUTED, DONE -> saga.setDeadlineAt(null);
        }
        saga.setUpdatedAt(now);
    }
}
