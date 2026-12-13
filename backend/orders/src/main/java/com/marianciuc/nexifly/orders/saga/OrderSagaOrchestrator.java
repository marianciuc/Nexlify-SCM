package com.marianciuc.nexifly.orders.saga;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.orders.config.OrdersProperties;
import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.SagaStep;
import com.marianciuc.nexifly.orders.domain.entity.DeliveryModes;
import com.marianciuc.nexifly.orders.domain.entity.DisputeEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderAllocationEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderInvoiceEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderSagaEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderShipmentEn;
import com.marianciuc.nexifly.orders.support.Json;
import com.marianciuc.nexifly.orders.saga.SagaMessages;
import com.marianciuc.nexifly.orders.sourcing.SourcingRequote;
import com.marianciuc.nexifly.orders.repository.DisputeRepository;
import com.marianciuc.nexifly.orders.repository.OrderInvoiceRepository;
import com.marianciuc.nexifly.orders.repository.OrderRepository;
import com.marianciuc.nexifly.orders.repository.OrderSagaRepository;
import com.marianciuc.nexifly.orders.repository.OrderShipmentRepository;

import tools.jackson.databind.JsonNode;

/**
 * Saga orchestrator (ADR-008, vault note 08 §5, flows 40/41). Reacts to participant replies, moves the order
 * through the FSM and writes the next command to the outbox in the same transaction. Late or unexpected events
 * are reconciled per note 08 §5.6 (compensate resources created for a cancelled order, otherwise log and ignore).
 * Handlers run inside the IdempotentConsumer transaction (duplicates never reach them).
 */
@Service
public class OrderSagaOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(OrderSagaOrchestrator.class);

    public static final String COMP_RELEASE = "RELEASE";
    public static final String COMP_INVOICES = "INVOICES";
    public static final String COMP_REFUND = "REFUND";
    public static final String COMP_SHIPMENTS = "SHIPMENTS";

    private final OrderRepository orders;
    private final OrderSagaRepository sagas;
    private final OrderShipmentRepository shipments;
    private final OrderInvoiceRepository invoices;
    private final DisputeRepository disputes;
    private final SagaMessages messages;
    private final OrdersProperties props;
    private final Clock clock;
    private final SourcingRequote requote;

    public OrderSagaOrchestrator(OrderRepository orders, OrderSagaRepository sagas, OrderShipmentRepository shipments,
                                 OrderInvoiceRepository invoices, DisputeRepository disputes, SagaMessages messages,
                                 OrdersProperties props, Clock clock, SourcingRequote requote) {
        this.requote = requote;
        this.orders = orders;
        this.sagas = sagas;
        this.shipments = shipments;
        this.invoices = invoices;
        this.disputes = disputes;
        this.messages = messages;
        this.props = props;
        this.clock = clock;
    }

    // ============================================================================ start (T1 / T3)

    /** T1/T3 actions: saga RESERVING (deadline now + 5 min), outbox OrderSubmitted + ReserveStock. */
    @Transactional
    public void startReservation(OrderEn order, OrderSagaEn saga) {
        Instant now = clock.instant();
        saga.moveTo(SagaStep.RESERVING, now.plus(props.reservationTimeout()), now);
        sagas.save(saga);
        messages.orderSubmitted(order);
        messages.reserveStock(order);
    }

    // ============================================================================ inventory-events

    @Transactional
    public void onStockReserved(JsonNode p) {
        OrderEn order = find(p);
        if (order == null) return;
        UUID reservationId = Json.uuid(p, "reservationId");
        if (order.getStatus().isCancelled()) {
            // note 08 §5.6: reservation arrived after the cancel → release it
            order.setReservationId(reservationId);
            messages.releaseReservation(order, "LATE_RESERVATION");
            return;
        }
        if (order.getStatus() != OrderStatus.SUBMITTED) {
            log.info("StockReserved ignored for order {} in {}", order.getOrderNumber(), order.getStatus());
            return;
        }
        order.getAllocations().clear();
        for (JsonNode a : p.path("allocations")) {
            OrderAllocationEn al = new OrderAllocationEn();
            al.setId(UUID.randomUUID());
            al.setWarehouseId(Json.str(a, "warehouseId"));
            al.setOfferId(Json.str(a, "offerId") != null ? Json.str(a, "offerId") : Json.str(a, "productId"));
            al.setBatchNumber(Json.str(a, "batchNumber"));
            al.setQuantity(Json.has(a, "qty") ? new BigDecimal(a.path("qty").asString()) : BigDecimal.ZERO);
            String expiry = Json.str(a, "expiryDate");
            al.setExpiryDate(expiry == null ? null : LocalDate.parse(expiry.substring(0, 10)));
            if (al.getWarehouseId() != null && al.getOfferId() != null) {
                order.addAllocation(al);
            }
        }
        // vault 39 §2.1 step 4: preferred allocation not honoured (ADR-012 fallback) → re-quote before invoicing
        if (requote.afterReservation(order) && DeliveryModes.isSeller(order.getDeliveryMode())) {
            // the re-quote prices the actual warehouses on the platform fleet (it never asks for the seller's own)
            log.info("order {}: re-quoted after ADR-012 fallback, delivery moves from the seller to the platform fleet",
                    order.getOrderNumber());
            order.setDeliveryMode(DeliveryModes.PLATFORM);
        }
        Instant now = clock.instant();
        transition(order, order.markReserved(reservationId, now));
        OrderSagaEn saga = saga(order);
        saga.moveTo(SagaStep.INVOICING, now.plus(props.invoicingTimeout()), now);
        saga.setExpectedInvoiceKinds(String.join(",", expectedInvoiceKinds(order)));
        messages.issueInvoices(order, expectedInvoiceKinds(order));
    }

    @Transactional
    public void onStockReservationFailed(JsonNode p) {
        OrderEn order = find(p);
        if (order == null || order.getStatus() != OrderStatus.SUBMITTED) return;
        StringBuilder detail = new StringBuilder("Brak towaru");
        for (JsonNode m : p.path("missing")) {
            detail.append("; ").append(Json.str(m, "offerId") != null ? Json.str(m, "offerId") : Json.str(m, "sku"))
                    .append(": ").append(m.path("available").asString("0")).append('/')
                    .append(m.path("requested").asString("?"));
        }
        transition(order, order.cancelOutOfStock(clock.instant(), detail.toString()));
        done(order);
        messages.orderCancelled(order, "OUT_OF_STOCK", false);
    }

    @Transactional
    public void onStockReservationReleased(JsonNode p) {
        OrderEn order = find(p);
        if (order == null) return;
        resolveCompensation(order, COMP_RELEASE);
    }

    /** Note 08 §8: inventory expired the soft reservation before orders cancelled → T16 without ReleaseReservation. */
    @Transactional
    public void onStockReservationExpired(JsonNode p) {
        OrderEn order = find(p);
        if (order == null || !order.getStatus().isAwaitingPayment()) return;
        cancel(order, "PAYMENT_TIMEOUT", null, "SYSTEM", "SYSTEM", "Upłynął termin płatności", false);
    }

    // ============================================================================ billing-events

    @Transactional
    public void onInvoiceIssued(JsonNode p) {
        OrderEn order = find(p);
        if (order == null) return;
        String kind = Json.str(p, "kind");
        if ("COMMISSION".equals(kind)) return;
        UUID invoiceId = Json.uuid(p, "invoiceId");
        if (invoiceId == null) throw new IllegalArgumentException("InvoiceIssued without invoiceId");
        OrderInvoiceEn inv = invoices.findById(invoiceId).orElseGet(OrderInvoiceEn::new);
        inv.setInvoiceId(invoiceId);
        inv.setOrderId(order.getId());
        inv.setNumber(Json.str(p, "invoiceNumber") == null ? "" : Json.str(p, "invoiceNumber"));
        inv.setKind(kind == null ? "GOODS" : kind);
        BigDecimal gross = Json.money(p, "gross");
        inv.setGross(gross == null ? BigDecimal.ZERO : gross);
        if (inv.getPaid() == null) inv.setPaid(BigDecimal.ZERO);
        if (inv.getStatus() == null) inv.setStatus("ISSUED");
        inv.setDueAt(Json.instant(p, "dueAt"));
        invoices.save(inv);

        if (order.getStatus().isCancelled()) {
            messages.cancelInvoices(order, "ORDER_CANCELLED");
            return;
        }
        if (order.getStatus() != OrderStatus.RESERVED) return;
        OrderSagaEn saga = saga(order);
        Set<String> issued = new LinkedHashSet<>();
        invoices.findByOrderIdOrderByKindAsc(order.getId()).forEach(i -> issued.add(i.getKind()));
        issued.add(inv.getKind());
        if (issued.containsAll(saga.expectedKinds())) {
            Instant now = clock.instant();
            Instant due = now.plus(Duration.ofHours(order.getPaymentWindowHours()));
            transition(order, order.markAwaitingPayment(now, due));
            saga.moveTo(SagaStep.AWAITING_PAYMENT, due, now);
        }
    }

    @Transactional
    public void onPaymentReceived(JsonNode p) {
        OrderEn order = find(p);
        if (order == null) return;
        if (order.getStatus().isCancelled()) {
            log.info("PaymentReceived for cancelled order {}: billing refunds late payments", order.getOrderNumber());
            return;
        }
        UUID invoiceId = Json.uuid(p, "invoiceId");
        BigDecimal amount = Json.money(p, "amount");
        BigDecimal invoicePaid = Json.money(p, "invoicePaid");
        if (invoiceId != null) {
            invoices.findById(invoiceId).ifPresent(inv -> {
                BigDecimal paid = invoicePaid != null ? invoicePaid
                        : inv.getPaid().add(amount == null ? BigDecimal.ZERO : amount);
                inv.setPaid(paid);
                inv.setStatus(paid.compareTo(inv.getGross()) >= 0 ? "PAID" : "PARTIALLY_PAID");
            });
        }
        BigDecimal paidSum = invoices.findByOrderIdOrderByKindAsc(order.getId()).stream()
                .map(OrderInvoiceEn::getPaid).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (paidSum.signum() == 0 && amount != null) {
            paidSum = order.getPaidGross().add(amount);
        }
        order.setPaidGross(paidSum.min(order.getTotalGross()));
        if (order.getStatus() == OrderStatus.PAYMENT_FAILED) {
            transition(order, order.resumeAwaitingPayment(clock.instant()));
        }
    }

    @Transactional
    public void onOrderPaymentCompleted(JsonNode p) {
        OrderEn order = find(p);
        if (order == null) return;
        if (order.getStatus() == OrderStatus.PAYMENT_FAILED) {
            transition(order, order.resumeAwaitingPayment(clock.instant()));
        }
        if (order.getStatus() != OrderStatus.AWAITING_PAYMENT) {
            log.info("OrderPaymentCompleted ignored for order {} in {}", order.getOrderNumber(), order.getStatus());
            return;
        }
        BigDecimal paidTotal = Json.money(p, "paidTotal");
        Instant now = clock.instant();
        transition(order, order.markPaid(now, paidTotal == null ? order.getTotalGross() : paidTotal, "Płatność"));
        invoices.findByOrderIdOrderByKindAsc(order.getId()).forEach(inv -> {
            if (!"CANCELLED".equals(inv.getStatus())) {
                inv.setPaid(inv.getGross());
                inv.setStatus("PAID");
            }
        });
        messages.confirmReservation(order);
        // T9 immediately after T7 (F-01: the old code never left PAID)
        transition(order, order.startProcessing(now));
        saga(order).moveTo(SagaStep.FULFILLING, order.getDeliveryWindowTo().plus(Duration.ofHours(24)), now);
        messages.createShipments(order);
    }

    @Transactional
    public void onPaymentFailed(JsonNode p) {
        OrderEn order = find(p);
        if (order == null || order.getStatus() != OrderStatus.AWAITING_PAYMENT) return;
        String failure = Json.str(p, "failureMessage") != null ? Json.str(p, "failureMessage")
                : Json.str(p, "failureCode") != null ? Json.str(p, "failureCode") : "Płatność odrzucona";
        transition(order, order.markPaymentFailed(clock.instant(), failure));
    }

    @Transactional
    public void onInvoiceCancelled(JsonNode p) {
        UUID invoiceId = Json.uuid(p, "invoiceId");
        if (invoiceId != null) {
            // billing: CANCELLED (unpaid) or CORRECTED (paid → faktura korygująca); older replies carry no status
            String status = Json.str(p, "invoiceStatus");
            invoices.findById(invoiceId).ifPresent(inv -> inv.setStatus(status != null ? status : "CANCELLED"));
        }
        OrderEn order = find(p);
        if (order != null) resolveCompensation(order, COMP_INVOICES);
    }

    @Transactional
    public void onRefundCompleted(JsonNode p) {
        OrderEn order = find(p);
        if (order != null) resolveCompensation(order, COMP_REFUND);
    }

    @Transactional
    public void onCreditNoteIssued(JsonNode p) {
        OrderEn order = find(p);
        if (order == null) return;
        UUID invoiceId = Json.uuid(p, "invoiceId");
        if (invoiceId != null && "CORRECTED".equals(Json.str(p, "invoiceStatus"))) {
            invoices.findById(invoiceId).ifPresent(inv -> inv.setStatus("CORRECTED"));
        }
        String number = Json.str(p, "creditNoteNumber");
        if (number != null) {
            disputes.findByOrderId(order.getId()).ifPresent(d -> {
                if (d.getCreditNoteNumber() == null) d.setCreditNoteNumber(number);
            });
        }
    }

    // ============================================================================ logistics-events

    @Transactional
    public void onShipmentsCreated(JsonNode p) {
        OrderEn order = find(p);
        if (order == null) return;
        for (JsonNode s : p.path("shipments")) {
            UUID id = Json.uuid(s, "shipmentId");
            if (id == null) continue;
            OrderShipmentEn sh = shipments.findById(id).orElseGet(OrderShipmentEn::new);
            sh.setShipmentId(id);
            sh.setOrderId(order.getId());
            sh.setShipmentNumber(Json.str(s, "shipmentNumber") == null ? "" : Json.str(s, "shipmentNumber"));
            sh.setWarehouseId(Json.str(s, "warehouseId"));
            if (sh.getStatus() == null) sh.setStatus(OrderShipmentEn.CREATED);
            shipments.save(sh);
        }
        if (order.getStatus().isCancelled()) {
            messages.cancelShipments(order, "ORDER_CANCELLED");
        }
    }

    @Transactional
    public void onShipmentPlanned(JsonNode p) {
        OrderEn order = find(p);
        if (order == null) return;
        OrderShipmentEn sh = shipment(order, p);
        if (OrderShipmentEn.CANCELLED.equals(sh.getStatus())) return;
        sh.setTripId(Json.uuid(p, "tripId"));
        if (Json.str(p, "tripNumber") != null) sh.setTripNumber(Json.str(p, "tripNumber"));
        if (Json.str(p, "driverName") != null) sh.setDriverName(Json.str(p, "driverName"));
        sh.setPickupEta(Json.instant(p, "pickupEta"));
        sh.setDeliveryEta(Json.instant(p, "deliveryEta"));
        if (OrderShipmentEn.CREATED.equals(sh.getStatus())) sh.setStatus(OrderShipmentEn.PLANNED);
        shipments.save(sh);
    }

    @Transactional
    public void onShipmentPickedUp(JsonNode p) {
        OrderEn order = find(p);
        if (order == null) return;
        OrderShipmentEn sh = shipment(order, p);
        sh.setStatus(OrderShipmentEn.PICKED_UP);
        sh.setPickedUpAt(Json.instant(p, "pickedUpAt") != null ? Json.instant(p, "pickedUpAt") : clock.instant());
        if (Json.str(p, "warehouseId") != null) sh.setWarehouseId(Json.str(p, "warehouseId"));
        if (Json.str(p, "tripNumber") != null) sh.setTripNumber(Json.str(p, "tripNumber"));
        if (Json.uuid(p, "tripId") != null) sh.setTripId(Json.uuid(p, "tripId"));
        shipments.save(sh);
        messages.consumeStock(order, sh);

        if (order.getStatus() == OrderStatus.CANCELLED) {
            // race with T17 (note 08 §5.6): goods left the warehouse of a cancelled order → moderator decides
            if (disputes.findByOrderId(order.getId()).isEmpty()) {
                DisputeEn d = newSystemDispute(order, "CANCELLED_IN_TRANSIT", "Towar odebrany po anulowaniu zamówienia");
                messages.orderDisputed(order, d);
            }
            return;
        }
        if (order.getStatus() != OrderStatus.IN_PROCESSING) return;
        boolean allPicked = shipments.findByOrderId(order.getId()).stream()
                .filter(s -> !OrderShipmentEn.CANCELLED.equals(s.getStatus()))
                .allMatch(s -> OrderShipmentEn.PICKED_UP.equals(s.getStatus())
                        || OrderShipmentEn.DELIVERED.equals(s.getStatus()));
        if (allPicked) {
            Instant now = clock.instant();
            transition(order, order.markShipped(now, sh.getTripNumber() != null ? "kurs " + sh.getTripNumber() : "Odebrano"));
            saga(order).moveTo(SagaStep.IN_DELIVERY, order.getDeliveryWindowTo().plus(Duration.ofHours(48)), now);
        }
    }

    @Transactional
    public void onShipmentDelivered(JsonNode p) {
        OrderEn order = find(p);
        if (order == null) return;
        OrderShipmentEn sh = shipment(order, p);
        sh.setStatus(OrderShipmentEn.DELIVERED);
        sh.setDeliveredAt(Json.instant(p, "deliveredAt") != null ? Json.instant(p, "deliveredAt") : clock.instant());
        sh.setInFull(Json.bool(p, "inFull", true));
        sh.setWithinWindow(Json.bool(p, "withinWindow", true));
        sh.setPodId(Json.str(p, "podId"));
        if (Json.str(p, "receivedBy") != null) sh.setReceivedBy(Json.str(p, "receivedBy"));
        shipments.save(sh);
        if (order.getStatus() != OrderStatus.SHIPPED) {
            log.info("ShipmentDelivered for order {} in {}: projection only", order.getOrderNumber(), order.getStatus());
            return;
        }
        List<OrderShipmentEn> all = shipments.findByOrderId(order.getId()).stream()
                .filter(s -> !OrderShipmentEn.CANCELLED.equals(s.getStatus())).toList();
        if (!all.stream().allMatch(s -> OrderShipmentEn.DELIVERED.equals(s.getStatus()))) return;
        boolean inFull = all.stream().allMatch(s -> !Boolean.FALSE.equals(s.getInFull()));
        boolean onTime = all.stream().allMatch(s -> !Boolean.FALSE.equals(s.getWithinWindow()));
        Instant now = clock.instant();
        transition(order, order.markDelivered(sh.getDeliveredAt(), inFull, onTime,
                sh.getReceivedBy() != null ? sh.getReceivedBy() : "Dostarczono"));
        if (!inFull) {
            // T11 → T13 immediately: a shortage on the PoD opens a system dispute
            DisputeEn d = newSystemDispute(order, "shortage", shortageText(p));
            transition(order, order.markDisputed(now, "SYSTEM", "Niedobór w PoD", "SHORTAGE"));
            saga(order).moveTo(SagaStep.DISPUTED, null, now);
            messages.orderDisputed(order, d);
        } else {
            saga(order).moveTo(SagaStep.CLOSING, now.plus(props.closingTimeout()), now);
        }
    }

    @Transactional
    public void onShipmentDeliveryFailed(JsonNode p) {
        OrderEn order = find(p);
        if (order == null) return;
        OrderShipmentEn sh = shipment(order, p);
        boolean willRetry = Json.bool(p, "willRetry", true);
        String stage = Json.str(p, "stage");
        if ("CANCELLED".equals(stage)) {
            sh.setStatus(OrderShipmentEn.CANCELLED);
            shipments.save(sh);
            resolveShipmentsCompensation(order);
            return;
        }
        if (willRetry) return;
        sh.setStatus(OrderShipmentEn.FAILED);
        shipments.save(sh);
        if (order.getStatus() == OrderStatus.SHIPPED && "DELIVERY".equals(stage)
                && disputes.findByOrderId(order.getId()).isEmpty()) {
            Instant now = clock.instant();
            DisputeEn d = newSystemDispute(order, "UNDELIVERABLE",
                    "Doręczenie nieudane: " + (Json.str(p, "reason") == null ? "" : Json.str(p, "reason")));
            transition(order, order.markDisputed(now, "SYSTEM", "Nie doręczono", "UNDELIVERABLE"));
            saga(order).moveTo(SagaStep.DISPUTED, null, now);
            messages.orderDisputed(order, d);
        }
    }

    @Transactional
    public void onShipmentCancelled(JsonNode p) {
        OrderEn order = find(p);
        if (order == null) return;
        OrderShipmentEn sh = shipment(order, p);
        sh.setStatus(OrderShipmentEn.CANCELLED);
        shipments.save(sh);
        resolveShipmentsCompensation(order);
    }

    // ============================================================================ lifecycle used by APIs and timeouts

    /**
     * T15/T16/T17 with the compensations of note 08 §5.2 chosen by the state the order is leaving.
     *
     * @param releaseReservation false when inventory already dropped the reservation (StockReservationExpired)
     */
    @Transactional
    public void cancel(OrderEn order, String reason, String message, String changedBy, String actor, String note,
                       boolean releaseReservation) {
        OrderStatus from = order.getStatus();
        boolean refund = order.getPaidGross().signum() > 0;
        Set<String> pending = new LinkedHashSet<>();
        transition(order, order.cancel(clock.instant(), changedBy, actor, reason, message, note));
        switch (from) {
            case DRAFT -> { }
            case SUBMITTED -> {
                if (releaseReservation) {
                    messages.releaseReservation(order, reason);
                    pending.add(COMP_RELEASE);
                }
            }
            case RESERVED, AWAITING_PAYMENT, PAYMENT_FAILED -> {
                if (releaseReservation) {
                    messages.releaseReservation(order, reason);
                    pending.add(COMP_RELEASE);
                }
                messages.cancelInvoices(order, reason);
                pending.add(COMP_INVOICES);
                if (refund) {
                    messages.refundPayment(order, order.getPaidGross(), reason);
                    trackRefund(pending, reason);
                }
            }
            case PAID, IN_PROCESSING -> {
                messages.cancelShipments(order, reason);
                pending.add(COMP_SHIPMENTS);
                messages.releaseReservation(order, reason);
                pending.add(COMP_RELEASE);
                messages.issueCreditNote(order, order.getTotalGross(), "ORDER_CANCELLED", null);
                if (refund) {
                    messages.refundPayment(order, order.getPaidGross(), reason);
                    trackRefund(pending, reason);
                }
            }
            case DISPUTED -> {
                // T15 handled by the dispute service (credit note + refund already written)
            }
            default -> throw new IllegalStateException("cancel from " + from);
        }
        OrderSagaEn saga = saga(order);
        Instant now = clock.instant();
        if (pending.isEmpty()) {
            saga.moveTo(SagaStep.DONE, null, now);
        } else {
            saga.moveTo(SagaStep.COMPENSATING, now.plus(props.compensationTimeout()), now);
        }
        saga.setPending(pending);
        messages.orderCancelled(order, reason, refund);
    }

    /**
     * Dispute refunds become a manual finance task in billing (RefundCompleted may come days later), so they are
     * not awaited by the COMPENSATING step and its timeout; other refunds are.
     */
    static void trackRefund(Set<String> pending, String reason) {
        if (reason == null || !reason.toUpperCase().contains("DISPUTE")) pending.add(COMP_REFUND);
    }

    /** T12 / T14. */
    @Transactional
    public void complete(OrderEn order, String changedBy, String note) {
        transition(order, order.complete(clock.instant(), changedBy, note));
        done(order);
        messages.orderCompleted(order);
    }

    /** Applies a transition result: publishes OrderStatusChanged (note 08 §3, every transition). */
    public void transition(OrderEn order, OrderEn.StatusChange change) {
        orders.save(order);
        messages.statusChanged(order, change);
        log.info("order {} {} -> {} by {}", order.getOrderNumber(), change.from(), change.to(), change.changedBy());
    }

    public OrderSagaEn saga(OrderEn order) {
        return sagas.findById(order.getId()).orElseGet(() -> sagas.save(
                OrderSagaEn.start(order.getId(), SagaStep.DONE, null, clock.instant())));
    }

    public DisputeEn newSystemDispute(OrderEn order, String reason, String description) {
        Instant now = clock.instant();
        DisputeEn d = new DisputeEn();
        d.setId(UUID.randomUUID());
        d.setNumber(nextDisputeNumber(now));
        d.setOrderId(order.getId());
        d.setOpenedBy("SYSTEM");
        d.setReason(reason);
        d.setDescription(description == null ? "" : description);
        d.setClaimGross(BigDecimal.ZERO.setScale(2));
        d.setStatus(DisputeEn.OPEN);
        d.setOpenedAt(now);
        d.setUpdatedAt(now);
        return disputes.save(d);
    }

    public String nextDisputeNumber(Instant now) {
        YearMonth ym = YearMonth.from(now.atZone(NexlifyTime.ZONE));
        return "SPR/%d/%02d/%04d".formatted(ym.getYear(), ym.getMonthValue(), orders.nextDisputeNumber());
    }

    public String nextOrderNumber(Instant now) {
        YearMonth ym = YearMonth.from(now.atZone(NexlifyTime.ZONE));
        return "ZAM/%d/%02d/%04d".formatted(ym.getYear(), ym.getMonthValue(), orders.nextOrderNumber());
    }

    /**
     * Invoices billing must issue: GOODS always; TRANSPORT (platform → buyer) for a priced platform delivery. A seller
     * delivery ({@code SELLER}, WS-6 §5.13) is a line of the seller's goods invoice, so no TRANSPORT invoice.
     */
    public static List<String> expectedInvoiceKinds(OrderEn order) {
        if (DeliveryModes.isSeller(order.getDeliveryMode())) return List.of("GOODS");
        return order.getDeliveryPriceNet().signum() > 0 ? List.of("GOODS", "TRANSPORT") : List.of("GOODS");
    }

    // ---------------------------------------------------------------------------------- internals

    private void done(OrderEn order) {
        saga(order).moveTo(SagaStep.DONE, null, clock.instant());
    }

    private void resolveCompensation(OrderEn order, String kind) {
        sagas.findById(order.getId()).ifPresent(saga -> {
            if (saga.getStep() == SagaStep.COMPENSATING && saga.resolveCompensation(kind)) {
                saga.moveTo(SagaStep.DONE, null, clock.instant());
            }
        });
    }

    private void resolveShipmentsCompensation(OrderEn order) {
        boolean allCancelled = shipments.findByOrderId(order.getId()).stream()
                .allMatch(s -> OrderShipmentEn.CANCELLED.equals(s.getStatus()));
        if (allCancelled) resolveCompensation(order, COMP_SHIPMENTS);
    }

    private OrderEn find(JsonNode p) {
        UUID orderId = Json.uuid(p, "orderId");
        if (orderId == null) throw new IllegalArgumentException("payload without orderId");
        OrderEn order = orders.findById(orderId).orElse(null);
        if (order == null) log.warn("event for unknown order {} ignored", orderId);
        return order;
    }

    private OrderShipmentEn shipment(OrderEn order, JsonNode p) {
        UUID id = Json.uuid(p, "shipmentId");
        if (id == null) throw new IllegalArgumentException("payload without shipmentId");
        return shipments.findById(id).orElseGet(() -> {
            OrderShipmentEn sh = new OrderShipmentEn();
            sh.setShipmentId(id);
            sh.setOrderId(order.getId());
            sh.setShipmentNumber(Json.str(p, "shipmentNumber") == null ? "" : Json.str(p, "shipmentNumber"));
            sh.setStatus(OrderShipmentEn.CREATED);
            return sh;
        });
    }

    private static String shortageText(JsonNode p) {
        StringBuilder sb = new StringBuilder("Niedobór przy dostawie");
        for (JsonNode s : p.path("shortages")) {
            sb.append("; ").append(Json.str(s, "offerId") != null ? Json.str(s, "offerId") : Json.str(s, "productId"))
                    .append(" × ").append(s.path("qty").asString(""));
        }
        return sb.toString();
    }


}
