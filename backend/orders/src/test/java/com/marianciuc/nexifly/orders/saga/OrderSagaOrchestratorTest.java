package com.marianciuc.nexifly.orders.saga;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.orders.config.OrdersProperties;
import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.SagaStep;
import com.marianciuc.nexifly.orders.domain.entity.DisputeEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderAllocationEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderInvoiceEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderSagaEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderShipmentEn;
import com.marianciuc.nexifly.orders.repository.DisputeRepository;
import com.marianciuc.nexifly.orders.repository.OrderInvoiceRepository;
import com.marianciuc.nexifly.orders.repository.OrderRepository;
import com.marianciuc.nexifly.orders.repository.OrderSagaRepository;
import com.marianciuc.nexifly.orders.repository.OrderShipmentRepository;
import com.marianciuc.nexifly.orders.sourcing.SourcingRequote;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Unit tests of the saga orchestrator branch logic (vault note 08 §3/§5, flow 41, note 16: T-ORD-05…07 and the
 * F1–F9 scenarios that IT-SAGA-01…10 run end-to-end). Repositories are in-memory fakes (Mockito answers over maps),
 * the outbox port {@link SagaMessages} is a mock, the clock is fixed and entities are real, so the FSM guards of
 * {@link OrderEn} are exercised for every transition T1–T17.
 */
class OrderSagaOrchestratorTest {

    static final Instant NOW = Instant.parse("2026-11-27T10:00:00Z");
    static final JsonMapper JSON = JsonMapper.builder().build();

    final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    final OrdersProperties props = new OrdersProperties(0, null, null, null, null, null, null, 0, null, null, null,
            null, null, null, null, false, null);

    OrderRepository orders;
    OrderSagaRepository sagas;
    OrderShipmentRepository shipments;
    OrderInvoiceRepository invoices;
    DisputeRepository disputes;
    SagaMessages messages;
    SourcingRequote requote;
    OrderSagaOrchestrator orchestrator;

    final Map<UUID, OrderEn> orderStore = new HashMap<>();
    final Map<UUID, OrderSagaEn> sagaStore = new HashMap<>();
    final Map<UUID, OrderShipmentEn> shipmentStore = new LinkedHashMap<>();
    final Map<UUID, OrderInvoiceEn> invoiceStore = new LinkedHashMap<>();
    final Map<UUID, DisputeEn> disputeStore = new LinkedHashMap<>();

    @BeforeEach
    void setUp() {
        orders = mock(OrderRepository.class);
        sagas = mock(OrderSagaRepository.class);
        shipments = mock(OrderShipmentRepository.class);
        invoices = mock(OrderInvoiceRepository.class);
        disputes = mock(DisputeRepository.class);
        messages = mock(SagaMessages.class);
        requote = mock(SourcingRequote.class);

        when(orders.findById(any())).thenAnswer(i -> Optional.ofNullable(orderStore.get(i.<UUID>getArgument(0))));
        when(orders.save(any())).thenAnswer(i -> i.getArgument(0));
        when(orders.nextDisputeNumber()).thenReturn(7L);
        when(orders.nextOrderNumber()).thenReturn(42L);

        when(sagas.findById(any())).thenAnswer(i -> Optional.ofNullable(sagaStore.get(i.<UUID>getArgument(0))));
        when(sagas.save(any())).thenAnswer(i -> {
            OrderSagaEn s = i.getArgument(0);
            sagaStore.put(s.getOrderId(), s);
            return s;
        });

        when(shipments.findById(any())).thenAnswer(i -> Optional.ofNullable(shipmentStore.get(i.<UUID>getArgument(0))));
        when(shipments.save(any())).thenAnswer(i -> {
            OrderShipmentEn s = i.getArgument(0);
            shipmentStore.put(s.getShipmentId(), s);
            return s;
        });
        when(shipments.findByOrderId(any())).thenAnswer(i -> shipmentStore.values().stream()
                .filter(s -> s.getOrderId().equals(i.getArgument(0))).toList());

        when(invoices.findById(any())).thenAnswer(i -> Optional.ofNullable(invoiceStore.get(i.<UUID>getArgument(0))));
        when(invoices.save(any())).thenAnswer(i -> {
            OrderInvoiceEn inv = i.getArgument(0);
            invoiceStore.put(inv.getInvoiceId(), inv);
            return inv;
        });
        when(invoices.findByOrderIdOrderByKindAsc(any())).thenAnswer(i -> invoiceStore.values().stream()
                .filter(v -> v.getOrderId().equals(i.getArgument(0))).toList());

        when(disputes.findByOrderId(any())).thenAnswer(i -> disputeStore.values().stream()
                .filter(d -> d.getOrderId().equals(i.getArgument(0))).findFirst());
        when(disputes.save(any())).thenAnswer(i -> {
            DisputeEn d = i.getArgument(0);
            disputeStore.put(d.getId(), d);
            return d;
        });

        orchestrator = new OrderSagaOrchestrator(orders, sagas, shipments, invoices, disputes, messages, props, clock,
                requote);
    }

    // ------------------------------------------------------------------------------------------------ fixtures

    /** An order driven to {@code status} through the real FSM transitions (paidGross stays 0). */
    OrderEn order(OrderStatus status) {
        OrderEn o = OrderEn.create(UUID.randomUUID(), "ZAM/2026/11/0001",
                status == OrderStatus.DRAFT ? OrderStatus.DRAFT : OrderStatus.SUBMITTED, NOW.minusSeconds(3600),
                "anna", "checkout");
        o.setTotalGross(new BigDecimal("1000.00"));
        SagaTestOrders.drive(o, status, NOW.minusSeconds(1800));
        assertThat(o.getStatus()).isEqualTo(status);
        o.setPaidGross(BigDecimal.ZERO.setScale(2));
        o.setReservationId(null);
        o.setDeliveredAt(null);
        o.setInFull(null);
        o.setOnTime(null);
        o.setDeliveryPriceNet(new BigDecimal("100.00"));
        o.setPaymentWindowHours((short) 48);
        o.setDeliveryWindowTo(NOW.plus(Duration.ofDays(2)));
        o.setSellerName("Agro");
        orderStore.put(o.getId(), o);
        return o;
    }

    OrderSagaEn saga(OrderEn o, SagaStep step, String... pending) {
        OrderSagaEn s = OrderSagaEn.start(o.getId(), step, NOW.plusSeconds(60), NOW);
        s.setPending(new LinkedHashSet<>(List.of(pending)));
        sagaStore.put(o.getId(), s);
        return s;
    }

    OrderShipmentEn shipment(OrderEn o, String status) {
        OrderShipmentEn s = new OrderShipmentEn();
        s.setShipmentId(UUID.randomUUID());
        s.setOrderId(o.getId());
        s.setShipmentNumber("DST/1");
        s.setStatus(status);
        shipmentStore.put(s.getShipmentId(), s);
        return s;
    }

    OrderInvoiceEn invoice(OrderEn o, String kind, String gross, String paid, String status) {
        OrderInvoiceEn inv = new OrderInvoiceEn();
        inv.setInvoiceId(UUID.randomUUID());
        inv.setOrderId(o.getId());
        inv.setKind(kind);
        inv.setGross(new BigDecimal(gross));
        inv.setPaid(new BigDecimal(paid));
        inv.setStatus(status);
        invoiceStore.put(inv.getInvoiceId(), inv);
        return inv;
    }

    DisputeEn dispute(OrderEn o, String status, String creditNote) {
        DisputeEn d = new DisputeEn();
        d.setId(UUID.randomUUID());
        d.setOrderId(o.getId());
        d.setStatus(status);
        d.setCreditNoteNumber(creditNote);
        disputeStore.put(d.getId(), d);
        return d;
    }

    /** Builds an event payload; {@code null} values are kept as JSON null. */
    static JsonNode p(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return JSON.valueToTree(m);
    }

    static Map<String, Object> m(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    static Map<String, String> money(String amount) {
        return Map.of("amount", amount, "currency", "PLN");
    }

    // ================================================================================================== common

    @Nested
    @DisplayName("events for unknown orders / malformed payloads")
    class Unknown {

        @Test
        void everyHandlerIgnoresAnUnknownOrder() {
            JsonNode unknown = p("orderId", UUID.randomUUID(), "shipmentId", UUID.randomUUID(),
                    "invoiceId", UUID.randomUUID());
            orchestrator.onStockReserved(unknown);
            orchestrator.onStockReservationFailed(unknown);
            orchestrator.onStockReservationReleased(unknown);
            orchestrator.onStockReservationExpired(unknown);
            orchestrator.onInvoiceIssued(unknown);
            orchestrator.onPaymentReceived(unknown);
            orchestrator.onOrderPaymentCompleted(unknown);
            orchestrator.onPaymentFailed(unknown);
            orchestrator.onInvoiceCancelled(unknown);
            orchestrator.onRefundCompleted(unknown);
            orchestrator.onCreditNoteIssued(unknown);
            orchestrator.onShipmentsCreated(unknown);
            orchestrator.onShipmentPlanned(unknown);
            orchestrator.onShipmentPickedUp(unknown);
            orchestrator.onShipmentDelivered(unknown);
            orchestrator.onShipmentDeliveryFailed(unknown);
            orchestrator.onShipmentCancelled(unknown);

            verifyNoInteractions(messages);
            assertThat(sagaStore).isEmpty();
            assertThat(shipmentStore).isEmpty();
        }

        @Test
        void payloadWithoutOrderIdIsRejected() {
            assertThatThrownBy(() -> orchestrator.onStockReserved(p("reservationId", UUID.randomUUID())))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("orderId");
        }

        @Test
        void shipmentEventWithoutShipmentIdIsRejected() {
            OrderEn o = order(OrderStatus.IN_PROCESSING);
            assertThatThrownBy(() -> orchestrator.onShipmentPickedUp(p("orderId", o.getId())))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("shipmentId");
        }
    }

    // ============================================================================================ inventory-events

    @Nested
    @DisplayName("inventory events (T4, T5, T16 by expiry)")
    class Inventory {

        @Test
        @DisplayName("T1/T3: startReservation → saga RESERVING (+5 min), OrderSubmitted + ReserveStock")
        void startReservation() {
            OrderEn o = order(OrderStatus.SUBMITTED);
            OrderSagaEn s = OrderSagaEn.start(o.getId(), SagaStep.RISK_REVIEW, null, NOW);

            orchestrator.startReservation(o, s);

            assertThat(sagaStore.get(o.getId()).getStep()).isEqualTo(SagaStep.RESERVING);
            assertThat(s.getDeadlineAt()).isEqualTo(NOW.plus(Duration.ofMinutes(5)));
            verify(messages).orderSubmitted(o);
            verify(messages).reserveStock(o);
        }

        @Test
        @DisplayName("T4: StockReserved maps allocations (offerId/productId fallback, invalid skipped), INVOICING")
        void stockReservedMovesToReservedAndIssuesInvoices() {
            OrderEn o = order(OrderStatus.SUBMITTED);
            saga(o, SagaStep.RESERVING);
            UUID reservation = UUID.randomUUID();

            orchestrator.onStockReserved(p("orderId", o.getId(), "reservationId", reservation, "allocations", List.of(
                    m("warehouseId", "wh-1", "offerId", "offer-1", "batchNumber", "B-1", "qty", "10",
                            "expiryDate", "2027-03-01T00:00:00Z"),
                    m("warehouseId", "wh-2", "productId", "prod-2"),
                    m("offerId", "offer-no-warehouse", "qty", 1),
                    m("warehouseId", "wh-3"))));

            assertThat(o.getStatus()).isEqualTo(OrderStatus.RESERVED);
            assertThat(o.getReservationId()).isEqualTo(reservation);
            assertThat(o.getAllocations()).extracting(OrderAllocationEn::getOfferId)
                    .containsExactly("offer-1", "prod-2");
            OrderAllocationEn first = o.getAllocations().getFirst();
            assertThat(first.getQuantity()).isEqualByComparingTo("10");
            assertThat(first.getExpiryDate()).isEqualTo(LocalDate.parse("2027-03-01"));
            OrderAllocationEn second = o.getAllocations().get(1);
            assertThat(second.getQuantity()).isEqualByComparingTo("0");
            assertThat(second.getExpiryDate()).isNull();

            OrderSagaEn s = sagaStore.get(o.getId());
            assertThat(s.getStep()).isEqualTo(SagaStep.INVOICING);
            assertThat(s.getDeadlineAt()).isEqualTo(NOW.plus(Duration.ofMinutes(5)));
            assertThat(s.expectedKinds()).containsExactly("GOODS", "TRANSPORT");
            verify(requote).afterReservation(o);
            verify(messages).issueInvoices(o, List.of("GOODS", "TRANSPORT"));
            verify(messages).statusChanged(eq(o), any());
        }

        @Test
        @DisplayName("T4 with free delivery: only the GOODS invoice is awaited")
        void stockReservedWithoutDeliveryPriceExpectsGoodsOnly() {
            OrderEn o = order(OrderStatus.SUBMITTED);
            o.setDeliveryPriceNet(BigDecimal.ZERO);
            saga(o, SagaStep.RESERVING);

            orchestrator.onStockReserved(p("orderId", o.getId(), "reservationId", UUID.randomUUID()));

            assertThat(sagaStore.get(o.getId()).expectedKinds()).containsExactly("GOODS");
            verify(messages).issueInvoices(o, List.of("GOODS"));
        }

        @ParameterizedTest
        @EnumSource(value = OrderStatus.class, names = {"CANCELLED", "CANCELLED_OUT_OF_STOCK"})
        @DisplayName("F9 / IT-SAGA-10: late StockReserved after cancel → ReleaseReservation(LATE_RESERVATION)")
        void lateReservationAfterCancelIsReleased(OrderStatus cancelled) {
            OrderEn o = order(cancelled);
            UUID reservation = UUID.randomUUID();

            orchestrator.onStockReserved(p("orderId", o.getId(), "reservationId", reservation));

            assertThat(o.getStatus()).isEqualTo(cancelled);
            assertThat(o.getReservationId()).isEqualTo(reservation);
            verify(messages).releaseReservation(o, "LATE_RESERVATION");
            verify(messages, never()).issueInvoices(any(), anyCollection());
        }

        @Test
        @DisplayName("duplicate / out-of-order StockReserved in RESERVED is ignored")
        void stockReservedOutOfOrderIsIgnored() {
            OrderEn o = order(OrderStatus.RESERVED);

            orchestrator.onStockReserved(p("orderId", o.getId(), "reservationId", UUID.randomUUID()));

            assertThat(o.getStatus()).isEqualTo(OrderStatus.RESERVED);
            verifyNoInteractions(messages, requote);
        }

        @Test
        @DisplayName("F1 / IT-SAGA-02: StockReservationFailed → CANCELLED_OUT_OF_STOCK with missing detail, saga DONE")
        void reservationFailedCancelsOutOfStock() {
            OrderEn o = order(OrderStatus.SUBMITTED);
            saga(o, SagaStep.RESERVING);

            orchestrator.onStockReservationFailed(p("orderId", o.getId(), "missing", List.of(
                    m("offerId", "offer-1", "available", 2, "requested", 5),
                    m("sku", "5900000000001"))));

            assertThat(o.getStatus()).isEqualTo(OrderStatus.CANCELLED_OUT_OF_STOCK);
            assertThat(o.getCancelMessage()).isEqualTo("Brak towaru; offer-1: 2/5; 5900000000001: 0/?");
            assertThat(sagaStore.get(o.getId()).getStep()).isEqualTo(SagaStep.DONE);
            verify(messages).orderCancelled(o, "OUT_OF_STOCK", false);
        }

        @Test
        void reservationFailedOutsideSubmittedIsIgnored() {
            OrderEn o = order(OrderStatus.RESERVED);
            orchestrator.onStockReservationFailed(p("orderId", o.getId()));
            assertThat(o.getStatus()).isEqualTo(OrderStatus.RESERVED);
            verifyNoInteractions(messages);
        }

        @Test
        @DisplayName("StockReservationReleased resolves the last pending compensation → saga DONE")
        void releasedResolvesLastCompensation() {
            OrderEn o = order(OrderStatus.CANCELLED);
            OrderSagaEn s = saga(o, SagaStep.COMPENSATING, "RELEASE");

            orchestrator.onStockReservationReleased(p("orderId", o.getId()));

            assertThat(s.getStep()).isEqualTo(SagaStep.DONE);
            assertThat(s.getDeadlineAt()).isNull();
        }

        @Test
        void releasedKeepsCompensatingWhileOthersPending() {
            OrderEn o = order(OrderStatus.CANCELLED);
            OrderSagaEn s = saga(o, SagaStep.COMPENSATING, "RELEASE", "INVOICES");

            orchestrator.onStockReservationReleased(p("orderId", o.getId()));

            assertThat(s.getStep()).isEqualTo(SagaStep.COMPENSATING);
            assertThat(s.pending()).containsExactly("INVOICES");
        }

        @Test
        void releasedOutsideCompensatingOrWithoutSagaChangesNothing() {
            OrderEn o = order(OrderStatus.CANCELLED);
            orchestrator.onStockReservationReleased(p("orderId", o.getId())); // no saga row at all
            assertThat(sagaStore).isEmpty();

            OrderSagaEn s = saga(o, SagaStep.DONE, "RELEASE");
            orchestrator.onStockReservationReleased(p("orderId", o.getId()));
            assertThat(s.getStep()).isEqualTo(SagaStep.DONE);
            assertThat(s.pending()).containsExactly("RELEASE");
        }

        @ParameterizedTest
        @EnumSource(value = OrderStatus.class, names = {"AWAITING_PAYMENT", "PAYMENT_FAILED"})
        @DisplayName("note 08 §8: StockReservationExpired → T16 PAYMENT_TIMEOUT without ReleaseReservation")
        void reservationExpiredCancelsWithoutRelease(OrderStatus unpaid) {
            OrderEn o = order(unpaid);
            saga(o, SagaStep.AWAITING_PAYMENT);

            orchestrator.onStockReservationExpired(p("orderId", o.getId()));

            assertThat(o.getStatus()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(o.getCancelReason()).isEqualTo("PAYMENT_TIMEOUT");
            verify(messages, never()).releaseReservation(any(), anyString());
            verify(messages).cancelInvoices(o, "PAYMENT_TIMEOUT");
            assertThat(sagaStore.get(o.getId()).pending()).containsExactly("INVOICES");
        }

        @Test
        void reservationExpiredAfterPaymentIsIgnored() {
            OrderEn o = order(OrderStatus.IN_PROCESSING);
            orchestrator.onStockReservationExpired(p("orderId", o.getId()));
            assertThat(o.getStatus()).isEqualTo(OrderStatus.IN_PROCESSING);
            verifyNoInteractions(messages);
        }
    }

    // ============================================================================================== billing-events

    @Nested
    @DisplayName("billing events (T6, T7+T9, T8, T8b, compensations)")
    class Billing {

        @Test
        void commissionInvoiceIsNotAwaited() {
            OrderEn o = order(OrderStatus.RESERVED);
            orchestrator.onInvoiceIssued(p("orderId", o.getId(), "invoiceId", UUID.randomUUID(), "kind", "COMMISSION"));
            assertThat(invoiceStore).isEmpty();
            assertThat(o.getStatus()).isEqualTo(OrderStatus.RESERVED);
        }

        @Test
        void invoiceWithoutIdIsRejected() {
            OrderEn o = order(OrderStatus.RESERVED);
            assertThatThrownBy(() -> orchestrator.onInvoiceIssued(p("orderId", o.getId(), "kind", "GOODS")))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        @DisplayName("T6: last expected invoice → AWAITING_PAYMENT, due = now + payment window")
        void allExpectedInvoicesMoveToAwaitingPayment() {
            OrderEn o = order(OrderStatus.RESERVED);
            OrderSagaEn s = saga(o, SagaStep.INVOICING);
            s.setExpectedInvoiceKinds("GOODS,TRANSPORT");

            orchestrator.onInvoiceIssued(p("orderId", o.getId(), "invoiceId", UUID.randomUUID(), "kind", "GOODS",
                    "invoiceNumber", "FV/1", "gross", money("800.00"), "dueAt", NOW.toString()));
            assertThat(o.getStatus()).isEqualTo(OrderStatus.RESERVED);
            assertThat(s.getStep()).isEqualTo(SagaStep.INVOICING);

            orchestrator.onInvoiceIssued(p("orderId", o.getId(), "invoiceId", UUID.randomUUID(), "kind", "TRANSPORT",
                    "invoiceNumber", "FV/2", "gross", "200.00"));

            assertThat(o.getStatus()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
            assertThat(o.getPaymentDueAt()).isEqualTo(NOW.plus(Duration.ofHours(48)));
            assertThat(s.getStep()).isEqualTo(SagaStep.AWAITING_PAYMENT);
            assertThat(s.getDeadlineAt()).isEqualTo(NOW.plus(Duration.ofHours(48)));
            assertThat(invoiceStore.values()).extracting(OrderInvoiceEn::getStatus).containsOnly("ISSUED");
        }

        @Test
        @DisplayName("duplicate InvoiceIssued updates the projection, keeps paid/status; defaults for missing fields")
        void redeliveredInvoiceKeepsPaymentState() {
            OrderEn o = order(OrderStatus.AWAITING_PAYMENT);
            OrderInvoiceEn existing = invoice(o, "GOODS", "800.00", "300.00", "PARTIALLY_PAID");

            orchestrator.onInvoiceIssued(p("orderId", o.getId(), "invoiceId", existing.getInvoiceId()));

            assertThat(existing.getKind()).isEqualTo("GOODS");
            assertThat(existing.getNumber()).isEmpty();
            assertThat(existing.getGross()).isEqualByComparingTo("0");
            assertThat(existing.getPaid()).isEqualByComparingTo("300.00");
            assertThat(existing.getStatus()).isEqualTo("PARTIALLY_PAID");
            assertThat(o.getStatus()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
            verifyNoInteractions(messages);
        }

        @Test
        @DisplayName("note 08 §5.6: InvoiceIssued for a cancelled order → CancelInvoices")
        void lateInvoiceForCancelledOrderIsCancelled() {
            OrderEn o = order(OrderStatus.CANCELLED);
            orchestrator.onInvoiceIssued(p("orderId", o.getId(), "invoiceId", UUID.randomUUID(), "kind", "GOODS"));
            verify(messages).cancelInvoices(o, "ORDER_CANCELLED");
        }

        @Test
        @DisplayName("T-ORD-06: partial PaymentReceived updates paid_gross only (invoicePaid given)")
        void partialPaymentUsesInvoicePaid() {
            OrderEn o = order(OrderStatus.AWAITING_PAYMENT);
            OrderInvoiceEn inv = invoice(o, "GOODS", "800.00", "0.00", "ISSUED");

            orchestrator.onPaymentReceived(p("orderId", o.getId(), "invoiceId", inv.getInvoiceId(),
                    "amount", money("300.00"), "invoicePaid", money("300.00")));

            assertThat(inv.getPaid()).isEqualByComparingTo("300.00");
            assertThat(inv.getStatus()).isEqualTo("PARTIALLY_PAID");
            assertThat(o.getPaidGross()).isEqualByComparingTo("300.00");
            assertThat(o.getStatus()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
            verify(messages, never()).statusChanged(any(), any());
        }

        @Test
        @DisplayName("PaymentReceived without invoicePaid adds the amount; full amount marks the invoice PAID")
        void paymentAccumulatesAmountAndMarksPaid() {
            OrderEn o = order(OrderStatus.AWAITING_PAYMENT);
            OrderInvoiceEn inv = invoice(o, "GOODS", "800.00", "300.00", "PARTIALLY_PAID");

            orchestrator.onPaymentReceived(p("orderId", o.getId(), "invoiceId", inv.getInvoiceId(),
                    "amount", money("500.00")));

            assertThat(inv.getPaid()).isEqualByComparingTo("800.00");
            assertThat(inv.getStatus()).isEqualTo("PAID");
            assertThat(o.getPaidGross()).isEqualByComparingTo("800.00");
        }

        @Test
        void paymentWithoutAnyAmountKeepsInvoicePaid() {
            OrderEn o = order(OrderStatus.AWAITING_PAYMENT);
            OrderInvoiceEn inv = invoice(o, "GOODS", "800.00", "100.00", "PARTIALLY_PAID");

            orchestrator.onPaymentReceived(p("orderId", o.getId(), "invoiceId", inv.getInvoiceId()));

            assertThat(inv.getPaid()).isEqualByComparingTo("100.00");
            assertThat(o.getPaidGross()).isEqualByComparingTo("100.00");
        }

        @Test
        @DisplayName("PaymentReceived before the invoice projection exists: amount added to paid_gross, capped at total")
        void paymentWithoutInvoiceProjectionFallsBackToOrderSum() {
            OrderEn o = order(OrderStatus.AWAITING_PAYMENT);
            o.setPaidGross(new BigDecimal("900.00"));

            orchestrator.onPaymentReceived(p("orderId", o.getId(), "invoiceId", UUID.randomUUID(),
                    "amount", money("250.00")));
            assertThat(o.getPaidGross()).isEqualByComparingTo("1000.00");

            OrderEn other = order(OrderStatus.AWAITING_PAYMENT);
            orchestrator.onPaymentReceived(p("orderId", other.getId()));
            assertThat(other.getPaidGross()).isEqualByComparingTo("0");
        }

        @Test
        @DisplayName("T8b: a payment on PAYMENT_FAILED resumes AWAITING_PAYMENT")
        void paymentAfterFailureResumes() {
            OrderEn o = order(OrderStatus.PAYMENT_FAILED);
            orchestrator.onPaymentReceived(p("orderId", o.getId(), "amount", money("10.00")));
            assertThat(o.getStatus()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
            assertThat(o.getPaidGross()).isEqualByComparingTo("10.00");
        }

        @Test
        @DisplayName("note 08 §5.6: PaymentReceived for a cancelled order is left to billing (auto refund)")
        void paymentForCancelledOrderIsIgnored() {
            OrderEn o = order(OrderStatus.CANCELLED);
            orchestrator.onPaymentReceived(p("orderId", o.getId(), "amount", money("10.00")));
            assertThat(o.getPaidGross()).isEqualByComparingTo("0");
            verifyNoInteractions(messages);
        }

        @Test
        @DisplayName("T7 + T9: OrderPaymentCompleted → PAID → IN_PROCESSING, FULFILLING, ConfirmReservation, CreateShipments")
        void paymentCompletedStartsFulfilment() {
            OrderEn o = order(OrderStatus.AWAITING_PAYMENT);
            OrderSagaEn s = saga(o, SagaStep.AWAITING_PAYMENT);
            OrderInvoiceEn goods = invoice(o, "GOODS", "800.00", "100.00", "PARTIALLY_PAID");
            OrderInvoiceEn cancelled = invoice(o, "TRANSPORT", "200.00", "0.00", "CANCELLED");

            orchestrator.onOrderPaymentCompleted(p("orderId", o.getId(), "paidTotal", money("1000.00")));

            assertThat(o.getStatus()).isEqualTo(OrderStatus.IN_PROCESSING);
            assertThat(o.getPaidGross()).isEqualByComparingTo("1000.00");
            assertThat(goods.getStatus()).isEqualTo("PAID");
            assertThat(goods.getPaid()).isEqualByComparingTo("800.00");
            assertThat(cancelled.getStatus()).isEqualTo("CANCELLED");
            assertThat(cancelled.getPaid()).isEqualByComparingTo("0");
            assertThat(s.getStep()).isEqualTo(SagaStep.FULFILLING);
            assertThat(s.getDeadlineAt()).isEqualTo(o.getDeliveryWindowTo().plus(Duration.ofHours(24)));
            verify(messages).confirmReservation(o);
            verify(messages).createShipments(o);
            ArgumentCaptor<OrderEn.StatusChange> changes = ArgumentCaptor.forClass(OrderEn.StatusChange.class);
            verify(messages, org.mockito.Mockito.times(2)).statusChanged(eq(o), changes.capture());
            assertThat(changes.getAllValues()).extracting(OrderEn.StatusChange::to)
                    .containsExactly(OrderStatus.PAID, OrderStatus.IN_PROCESSING);
        }

        @Test
        @DisplayName("OrderPaymentCompleted on PAYMENT_FAILED: T8b then T7/T9; missing paidTotal = totalGross")
        void paymentCompletedAfterFailure() {
            OrderEn o = order(OrderStatus.PAYMENT_FAILED);
            saga(o, SagaStep.AWAITING_PAYMENT);

            orchestrator.onOrderPaymentCompleted(p("orderId", o.getId()));

            assertThat(o.getStatus()).isEqualTo(OrderStatus.IN_PROCESSING);
            assertThat(o.getPaidGross()).isEqualByComparingTo("1000.00");
        }

        @Test
        void duplicatePaymentCompletedIsIgnored() {
            OrderEn o = order(OrderStatus.IN_PROCESSING);
            orchestrator.onOrderPaymentCompleted(p("orderId", o.getId()));
            assertThat(o.getStatus()).isEqualTo(OrderStatus.IN_PROCESSING);
            verifyNoInteractions(messages);
        }

        @ParameterizedTest(name = "[{index}] {0}")
        @ValueSource(strings = {"message", "code", "none"})
        @DisplayName("F4 / IT-SAGA-05: PaymentFailed → PAYMENT_FAILED with failureMessage, failureCode or default")
        void paymentFailed(String variant) {
            OrderEn o = order(OrderStatus.AWAITING_PAYMENT);
            JsonNode payload = switch (variant) {
                case "message" -> p("orderId", o.getId(), "failureMessage", "Karta odrzucona", "failureCode", "card");
                case "code" -> p("orderId", o.getId(), "failureCode", "card_declined");
                default -> p("orderId", o.getId());
            };

            orchestrator.onPaymentFailed(payload);

            assertThat(o.getStatus()).isEqualTo(OrderStatus.PAYMENT_FAILED);
            assertThat(o.getPaymentFailure()).isEqualTo(switch (variant) {
                case "message" -> "Karta odrzucona";
                case "code" -> "card_declined";
                default -> "Płatność odrzucona";
            });
        }

        @Test
        void paymentFailedOutsideAwaitingPaymentIsIgnored() {
            OrderEn o = order(OrderStatus.PAID);
            orchestrator.onPaymentFailed(p("orderId", o.getId(), "failureCode", "x"));
            assertThat(o.getStatus()).isEqualTo(OrderStatus.PAID);
        }

        @Test
        @DisplayName("InvoiceCancelled marks the projection and resolves INVOICES")
        void invoiceCancelledResolvesCompensation() {
            OrderEn o = order(OrderStatus.CANCELLED);
            OrderInvoiceEn inv = invoice(o, "GOODS", "800.00", "0.00", "ISSUED");
            OrderSagaEn s = saga(o, SagaStep.COMPENSATING, "INVOICES");

            orchestrator.onInvoiceCancelled(p("orderId", o.getId(), "invoiceId", inv.getInvoiceId()));

            assertThat(inv.getStatus()).isEqualTo("CANCELLED");
            assertThat(s.getStep()).isEqualTo(SagaStep.DONE);
        }

        @Test
        void invoiceCancelledWithoutKnownInvoiceOrOrderIsTolerated() {
            OrderEn o = order(OrderStatus.CANCELLED);
            OrderSagaEn s = saga(o, SagaStep.COMPENSATING, "INVOICES", "REFUND");
            orchestrator.onInvoiceCancelled(p("orderId", o.getId()));
            orchestrator.onInvoiceCancelled(p("orderId", o.getId(), "invoiceId", UUID.randomUUID()));
            assertThat(s.pending()).containsExactly("REFUND");

            orchestrator.onInvoiceCancelled(p("orderId", UUID.randomUUID(), "invoiceId", UUID.randomUUID()));
            assertThat(s.getStep()).isEqualTo(SagaStep.COMPENSATING);
        }

        @Test
        void refundCompletedResolvesRefund() {
            OrderEn o = order(OrderStatus.CANCELLED);
            OrderSagaEn s = saga(o, SagaStep.COMPENSATING, "REFUND");
            orchestrator.onRefundCompleted(p("orderId", o.getId()));
            assertThat(s.getStep()).isEqualTo(SagaStep.DONE);
        }

        @Test
        @DisplayName("CreditNoteIssued fills the dispute's credit note once")
        void creditNoteIsRecordedOnce() {
            OrderEn o = order(OrderStatus.DISPUTED);
            DisputeEn d = dispute(o, DisputeEn.OPEN, null);

            orchestrator.onCreditNoteIssued(p("orderId", o.getId(), "creditNoteNumber", "FK/1"));
            assertThat(d.getCreditNoteNumber()).isEqualTo("FK/1");

            orchestrator.onCreditNoteIssued(p("orderId", o.getId(), "creditNoteNumber", "FK/2"));
            assertThat(d.getCreditNoteNumber()).isEqualTo("FK/1");

            orchestrator.onCreditNoteIssued(p("orderId", o.getId()));
            assertThat(d.getCreditNoteNumber()).isEqualTo("FK/1");
        }

        @Test
        void creditNoteWithoutDisputeIsIgnored() {
            OrderEn o = order(OrderStatus.CANCELLED);
            orchestrator.onCreditNoteIssued(p("orderId", o.getId(), "creditNoteNumber", "FK/1"));
            assertThat(disputeStore).isEmpty();
        }
    }

    // ============================================================================================ logistics-events

    @Nested
    @DisplayName("logistics events (T10, T11, T13, F8)")
    class Logistics {

        @Test
        @DisplayName("ShipmentsCreated stores projections, skips entries without id, keeps existing status")
        void shipmentsCreated() {
            OrderEn o = order(OrderStatus.IN_PROCESSING);
            OrderShipmentEn existing = shipment(o, OrderShipmentEn.PLANNED);
            UUID fresh = UUID.randomUUID();

            orchestrator.onShipmentsCreated(p("orderId", o.getId(), "shipments", List.of(
                    m("shipmentId", existing.getShipmentId(), "shipmentNumber", "DST/9", "warehouseId", "wh-1"),
                    m("shipmentId", fresh, "warehouseId", "wh-2"),
                    m("shipmentNumber", "no-id"))));

            assertThat(shipmentStore).hasSize(2);
            assertThat(existing.getStatus()).isEqualTo(OrderShipmentEn.PLANNED);
            assertThat(existing.getShipmentNumber()).isEqualTo("DST/9");
            assertThat(shipmentStore.get(fresh).getStatus()).isEqualTo(OrderShipmentEn.CREATED);
            assertThat(shipmentStore.get(fresh).getShipmentNumber()).isEmpty();
            verify(messages, never()).cancelShipments(any(), anyString());
        }

        @Test
        @DisplayName("note 08 §5.6: ShipmentsCreated after cancel → CancelShipments")
        void shipmentsCreatedForCancelledOrderAreCancelled() {
            OrderEn o = order(OrderStatus.CANCELLED);
            orchestrator.onShipmentsCreated(p("orderId", o.getId(), "shipments",
                    List.of(m("shipmentId", UUID.randomUUID()))));
            verify(messages).cancelShipments(o, "ORDER_CANCELLED");
        }

        @Test
        @DisplayName("ShipmentPlanned sets trip and ETA, CREATED → PLANNED")
        void shipmentPlanned() {
            OrderEn o = order(OrderStatus.IN_PROCESSING);
            OrderShipmentEn sh = shipment(o, OrderShipmentEn.CREATED);
            UUID trip = UUID.randomUUID();

            orchestrator.onShipmentPlanned(p("orderId", o.getId(), "shipmentId", sh.getShipmentId(), "tripId", trip,
                    "tripNumber", "TR-1", "driverName", "Jan", "pickupEta", NOW.toString(),
                    "deliveryEta", NOW.plusSeconds(3600).toString()));

            assertThat(sh.getStatus()).isEqualTo(OrderShipmentEn.PLANNED);
            assertThat(sh.getTripId()).isEqualTo(trip);
            assertThat(sh.getTripNumber()).isEqualTo("TR-1");
            assertThat(sh.getDriverName()).isEqualTo("Jan");
            assertThat(sh.getDeliveryEta()).isEqualTo(NOW.plusSeconds(3600));
        }

        @Test
        @DisplayName("re-planning a picked-up shipment keeps its status and previous trip number/driver")
        void shipmentReplannedKeepsStatus() {
            OrderEn o = order(OrderStatus.IN_PROCESSING);
            OrderShipmentEn sh = shipment(o, OrderShipmentEn.PICKED_UP);
            sh.setTripNumber("TR-OLD");
            sh.setDriverName("Ewa");

            orchestrator.onShipmentPlanned(p("orderId", o.getId(), "shipmentId", sh.getShipmentId()));

            assertThat(sh.getStatus()).isEqualTo(OrderShipmentEn.PICKED_UP);
            assertThat(sh.getTripNumber()).isEqualTo("TR-OLD");
            assertThat(sh.getDriverName()).isEqualTo("Ewa");
        }

        @Test
        @DisplayName("note 08 §5.6: ShipmentPlanned for a cancelled shipment is ignored")
        void plannedCancelledShipmentIsIgnored() {
            OrderEn o = order(OrderStatus.CANCELLED);
            OrderShipmentEn sh = shipment(o, OrderShipmentEn.CANCELLED);
            orchestrator.onShipmentPlanned(p("orderId", o.getId(), "shipmentId", sh.getShipmentId(), "tripNumber", "T"));
            assertThat(sh.getTripNumber()).isNull();
            verify(shipments, never()).save(sh);
        }

        @Test
        @DisplayName("T10: last ShipmentPickedUp → SHIPPED, IN_DELIVERY; ConsumeStock per pickup; cancelled ones ignored")
        void lastPickupShipsOrder() {
            OrderEn o = order(OrderStatus.IN_PROCESSING);
            OrderSagaEn s = saga(o, SagaStep.FULFILLING);
            OrderShipmentEn first = shipment(o, OrderShipmentEn.PLANNED);
            OrderShipmentEn second = shipment(o, OrderShipmentEn.PLANNED);
            shipment(o, OrderShipmentEn.CANCELLED);
            UUID trip = UUID.randomUUID();

            orchestrator.onShipmentPickedUp(p("orderId", o.getId(), "shipmentId", first.getShipmentId(),
                    "pickedUpAt", NOW.minusSeconds(60).toString(), "warehouseId", "wh-9", "tripNumber", "TR-7",
                    "tripId", trip));
            assertThat(o.getStatus()).isEqualTo(OrderStatus.IN_PROCESSING);
            assertThat(first.getPickedUpAt()).isEqualTo(NOW.minusSeconds(60));
            assertThat(first.getWarehouseId()).isEqualTo("wh-9");
            assertThat(first.getTripId()).isEqualTo(trip);

            orchestrator.onShipmentPickedUp(p("orderId", o.getId(), "shipmentId", second.getShipmentId()));

            assertThat(second.getPickedUpAt()).isEqualTo(NOW);
            assertThat(o.getStatus()).isEqualTo(OrderStatus.SHIPPED);
            assertThat(s.getStep()).isEqualTo(SagaStep.IN_DELIVERY);
            assertThat(s.getDeadlineAt()).isEqualTo(o.getDeliveryWindowTo().plus(Duration.ofHours(48)));
            verify(messages).consumeStock(o, first);
            verify(messages).consumeStock(o, second);
            assertThat(o.getHistory().getLast().getNote()).isEqualTo("Odebrano");
        }

        @Test
        void pickupWithTripNumberUsesItInTheHistoryNote() {
            OrderEn o = order(OrderStatus.IN_PROCESSING);
            saga(o, SagaStep.FULFILLING);
            OrderShipmentEn sh = shipment(o, OrderShipmentEn.PLANNED);
            sh.setTripNumber("TR-3");

            orchestrator.onShipmentPickedUp(p("orderId", o.getId(), "shipmentId", sh.getShipmentId()));

            assertThat(o.getStatus()).isEqualTo(OrderStatus.SHIPPED);
            assertThat(o.getHistory().getLast().getNote()).isEqualTo("kurs TR-3");
        }

        @Test
        @DisplayName("F8 / IT-SAGA-09: pickup after cancel → ConsumeStock + OrderDisputed{CANCELLED_IN_TRANSIT} once")
        void pickupAfterCancelOpensDisputeOnce() {
            OrderEn o = order(OrderStatus.CANCELLED);
            UUID shipmentId = UUID.randomUUID(); // unknown shipment → created on the fly

            orchestrator.onShipmentPickedUp(p("orderId", o.getId(), "shipmentId", shipmentId, "shipmentNumber", "DST/5"));

            assertThat(o.getStatus()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(shipmentStore.get(shipmentId).getShipmentNumber()).isEqualTo("DST/5");
            assertThat(disputeStore.values()).singleElement().satisfies(d -> {
                assertThat(d.getReason()).isEqualTo("CANCELLED_IN_TRANSIT");
                assertThat(d.getOpenedBy()).isEqualTo("SYSTEM");
                assertThat(d.getNumber()).isEqualTo("SPR/2026/11/0007");
            });
            verify(messages).consumeStock(eq(o), any());
            verify(messages).orderDisputed(eq(o), any());

            orchestrator.onShipmentPickedUp(p("orderId", o.getId(), "shipmentId", UUID.randomUUID()));
            assertThat(disputeStore).hasSize(1);
            verify(messages).orderDisputed(eq(o), any());
        }

        @Test
        void pickupInAnotherStateOnlyUpdatesTheProjection() {
            OrderEn o = order(OrderStatus.SHIPPED);
            OrderShipmentEn sh = shipment(o, OrderShipmentEn.PICKED_UP);
            orchestrator.onShipmentPickedUp(p("orderId", o.getId(), "shipmentId", sh.getShipmentId()));
            assertThat(o.getStatus()).isEqualTo(OrderStatus.SHIPPED);
            verify(messages, never()).statusChanged(any(), any());
        }

        @Test
        @DisplayName("T11: last ShipmentDelivered in full → DELIVERED, saga CLOSING (+72 h)")
        void deliveredInFullMovesToClosing() {
            OrderEn o = order(OrderStatus.SHIPPED);
            OrderSagaEn s = saga(o, SagaStep.IN_DELIVERY);
            OrderShipmentEn a = shipment(o, OrderShipmentEn.PICKED_UP);
            OrderShipmentEn b = shipment(o, OrderShipmentEn.PICKED_UP);
            shipment(o, OrderShipmentEn.CANCELLED);
            Instant deliveredAt = NOW.minusSeconds(120);

            orchestrator.onShipmentDelivered(p("orderId", o.getId(), "shipmentId", a.getShipmentId(),
                    "deliveredAt", deliveredAt.toString(), "podId", "POD-1", "receivedBy", "Kowalski"));
            assertThat(o.getStatus()).isEqualTo(OrderStatus.SHIPPED);
            assertThat(a.getReceivedBy()).isEqualTo("Kowalski");

            orchestrator.onShipmentDelivered(p("orderId", o.getId(), "shipmentId", b.getShipmentId(),
                    "withinWindow", false));

            assertThat(o.getStatus()).isEqualTo(OrderStatus.DELIVERED);
            assertThat(o.getInFull()).isTrue();
            assertThat(o.getOnTime()).isFalse();
            assertThat(o.getDeliveredAt()).isEqualTo(NOW);
            assertThat(o.getHistory().getLast().getNote()).isEqualTo("Dostarczono");
            assertThat(s.getStep()).isEqualTo(SagaStep.CLOSING);
            assertThat(s.getDeadlineAt()).isEqualTo(NOW.plus(Duration.ofHours(72)));
        }

        @Test
        @DisplayName("T-ORD-07 / T11→T13: inFull=false → DISPUTED with a SYSTEM shortage dispute")
        void shortDeliveryOpensDispute() {
            OrderEn o = order(OrderStatus.SHIPPED);
            OrderSagaEn s = saga(o, SagaStep.IN_DELIVERY);
            OrderShipmentEn sh = shipment(o, OrderShipmentEn.PICKED_UP);

            orchestrator.onShipmentDelivered(p("orderId", o.getId(), "shipmentId", sh.getShipmentId(),
                    "inFull", false, "receivedBy", "Nowak", "shortages", List.of(
                            m("offerId", "offer-1", "qty", "2"), m("productId", "prod-2"))));

            assertThat(o.getStatus()).isEqualTo(OrderStatus.DISPUTED);
            assertThat(o.getInFull()).isFalse();
            assertThat(s.getStep()).isEqualTo(SagaStep.DISPUTED);
            assertThat(s.getDeadlineAt()).isNull();
            assertThat(disputeStore.values()).singleElement().satisfies(d -> {
                assertThat(d.getReason()).isEqualTo("shortage");
                assertThat(d.getDescription()).isEqualTo("Niedobór przy dostawie; offer-1 × 2; prod-2 × ");
                assertThat(d.getStatus()).isEqualTo(DisputeEn.OPEN);
            });
            verify(messages).orderDisputed(eq(o), any());
        }

        @Test
        void deliveredOutsideShippedIsProjectionOnly() {
            OrderEn o = order(OrderStatus.IN_PROCESSING);
            OrderShipmentEn sh = shipment(o, OrderShipmentEn.PICKED_UP);
            orchestrator.onShipmentDelivered(p("orderId", o.getId(), "shipmentId", sh.getShipmentId()));
            assertThat(sh.getStatus()).isEqualTo(OrderShipmentEn.DELIVERED);
            assertThat(o.getStatus()).isEqualTo(OrderStatus.IN_PROCESSING);
        }

        @Test
        @DisplayName("DeliveryFailed stage=CANCELLED marks the shipment and resolves SHIPMENTS when all cancelled")
        void deliveryFailedCancelledResolvesCompensation() {
            OrderEn o = order(OrderStatus.CANCELLED);
            OrderSagaEn s = saga(o, SagaStep.COMPENSATING, "SHIPMENTS");
            OrderShipmentEn sh = shipment(o, OrderShipmentEn.PLANNED);

            orchestrator.onShipmentDeliveryFailed(p("orderId", o.getId(), "shipmentId", sh.getShipmentId(),
                    "stage", "CANCELLED"));

            assertThat(sh.getStatus()).isEqualTo(OrderShipmentEn.CANCELLED);
            assertThat(s.getStep()).isEqualTo(SagaStep.DONE);
        }

        @Test
        void deliveryFailedWithRetryChangesNothing() {
            OrderEn o = order(OrderStatus.SHIPPED);
            OrderShipmentEn sh = shipment(o, OrderShipmentEn.PICKED_UP);
            orchestrator.onShipmentDeliveryFailed(p("orderId", o.getId(), "shipmentId", sh.getShipmentId(),
                    "stage", "DELIVERY"));
            assertThat(sh.getStatus()).isEqualTo(OrderShipmentEn.PICKED_UP);
            assertThat(o.getStatus()).isEqualTo(OrderStatus.SHIPPED);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = "brak odbiorcy")
        @DisplayName("T13a: final delivery failure in SHIPPED → DISPUTED{UNDELIVERABLE}")
        void finalDeliveryFailureOpensDispute(String reason) {
            OrderEn o = order(OrderStatus.SHIPPED);
            OrderSagaEn s = saga(o, SagaStep.IN_DELIVERY);
            OrderShipmentEn sh = shipment(o, OrderShipmentEn.PICKED_UP);

            orchestrator.onShipmentDeliveryFailed(p("orderId", o.getId(), "shipmentId", sh.getShipmentId(),
                    "stage", "DELIVERY", "willRetry", false, "reason", reason));

            assertThat(sh.getStatus()).isEqualTo(OrderShipmentEn.FAILED);
            assertThat(o.getStatus()).isEqualTo(OrderStatus.DISPUTED);
            assertThat(s.getStep()).isEqualTo(SagaStep.DISPUTED);
            assertThat(disputeStore.values()).singleElement().satisfies(d -> {
                assertThat(d.getReason()).isEqualTo("UNDELIVERABLE");
                assertThat(d.getDescription()).isEqualTo("Doręczenie nieudane: " + (reason == null ? "" : reason));
            });
        }

        @Test
        @DisplayName("final failure without a dispute trigger: pickup stage, not SHIPPED, or dispute already open")
        void finalFailureWithoutDispute() {
            OrderEn pickup = order(OrderStatus.SHIPPED);
            OrderShipmentEn a = shipment(pickup, OrderShipmentEn.PLANNED);
            orchestrator.onShipmentDeliveryFailed(p("orderId", pickup.getId(), "shipmentId", a.getShipmentId(),
                    "stage", "PICKUP", "willRetry", false));
            assertThat(a.getStatus()).isEqualTo(OrderShipmentEn.FAILED);
            assertThat(pickup.getStatus()).isEqualTo(OrderStatus.SHIPPED);

            OrderEn processing = order(OrderStatus.IN_PROCESSING);
            OrderShipmentEn b = shipment(processing, OrderShipmentEn.PLANNED);
            orchestrator.onShipmentDeliveryFailed(p("orderId", processing.getId(), "shipmentId", b.getShipmentId(),
                    "stage", "DELIVERY", "willRetry", false));
            assertThat(processing.getStatus()).isEqualTo(OrderStatus.IN_PROCESSING);

            OrderEn disputed = order(OrderStatus.SHIPPED);
            dispute(disputed, DisputeEn.OPEN, null);
            OrderShipmentEn c = shipment(disputed, OrderShipmentEn.PICKED_UP);
            orchestrator.onShipmentDeliveryFailed(p("orderId", disputed.getId(), "shipmentId", c.getShipmentId(),
                    "stage", "DELIVERY", "willRetry", false));
            assertThat(disputed.getStatus()).isEqualTo(OrderStatus.SHIPPED);

            assertThat(disputeStore).hasSize(1);
            verify(messages, never()).orderDisputed(any(), any());
        }

        @Test
        @DisplayName("ShipmentCancelled resolves SHIPMENTS only after the last shipment is cancelled")
        void shipmentCancelled() {
            OrderEn o = order(OrderStatus.CANCELLED);
            OrderSagaEn s = saga(o, SagaStep.COMPENSATING, "SHIPMENTS", "REFUND");
            OrderShipmentEn a = shipment(o, OrderShipmentEn.PLANNED);
            OrderShipmentEn b = shipment(o, OrderShipmentEn.CREATED);

            orchestrator.onShipmentCancelled(p("orderId", o.getId(), "shipmentId", a.getShipmentId()));
            assertThat(s.pending()).containsExactly("SHIPMENTS", "REFUND");

            orchestrator.onShipmentCancelled(p("orderId", o.getId(), "shipmentId", b.getShipmentId()));
            assertThat(s.pending()).containsExactly("REFUND");
            assertThat(s.getStep()).isEqualTo(SagaStep.COMPENSATING);
        }
    }

    // =========================================================================================== cancel / complete

    @Nested
    @DisplayName("cancel T15/T16/T17 with compensations of note 08 §5.2, complete T12/T14")
    class Lifecycle {

        List<String> commands(OrderEn o) {
            List<String> out = new ArrayList<>();
            org.mockito.Mockito.mockingDetails(messages).getInvocations().forEach(i -> {
                if (i.getArguments().length > 0 && i.getArguments()[0] == o) out.add(i.getMethod().getName());
            });
            return out;
        }

        @Test
        @DisplayName("T16 from DRAFT: no compensation, saga DONE")
        void cancelDraft() {
            OrderEn o = order(OrderStatus.DRAFT);
            orchestrator.cancel(o, "RISK_REJECTED", null, "SYSTEM", "SYSTEM", "odrzucono", true);
            assertThat(o.getStatus()).isEqualTo(OrderStatus.CANCELLED);
            OrderSagaEn s = sagaStore.get(o.getId());
            assertThat(s.getStep()).isEqualTo(SagaStep.DONE);
            assertThat(s.pending()).isEmpty();
            assertThat(commands(o)).containsExactly("statusChanged", "orderCancelled");
        }

        @Test
        @DisplayName("T16 from SUBMITTED: ReleaseReservation, COMPENSATING (+10 min)")
        void cancelSubmitted() {
            OrderEn o = order(OrderStatus.SUBMITTED);
            orchestrator.cancel(o, "BUYER", "x", "anna", "BUYER", "n", true);
            OrderSagaEn s = sagaStore.get(o.getId());
            assertThat(s.getStep()).isEqualTo(SagaStep.COMPENSATING);
            assertThat(s.getDeadlineAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
            assertThat(s.pending()).containsExactly("RELEASE");
            verify(messages).releaseReservation(o, "BUYER");
            verify(messages).orderCancelled(o, "BUYER", false);
        }

        @Test
        void cancelSubmittedWithoutReleaseIsDone() {
            OrderEn o = order(OrderStatus.SUBMITTED);
            orchestrator.cancel(o, "BUYER", null, "anna", "BUYER", null, false);
            assertThat(sagaStore.get(o.getId()).getStep()).isEqualTo(SagaStep.DONE);
            verify(messages, never()).releaseReservation(any(), anyString());
        }

        @Test
        @DisplayName("F6 / IT-SAGA-07: T16 from RESERVED → ReleaseReservation + CancelInvoices, no refund")
        void cancelReserved() {
            OrderEn o = order(OrderStatus.RESERVED);
            orchestrator.cancel(o, "BUYER", null, "anna", "BUYER", null, true);
            assertThat(sagaStore.get(o.getId()).pending()).containsExactly("RELEASE", "INVOICES");
            verify(messages, never()).refundPayment(any(), any(), anyString());
        }

        @Test
        @DisplayName("F5 / IT-SAGA-06: T16 from AWAITING_PAYMENT with paidGross > 0 → RefundPayment(paidGross)")
        void cancelAwaitingPaymentWithPartialPayment() {
            OrderEn o = order(OrderStatus.AWAITING_PAYMENT);
            o.setPaidGross(new BigDecimal("300.00"));
            orchestrator.cancel(o, "PAYMENT_TIMEOUT", null, "SYSTEM", "SYSTEM", null, true);
            assertThat(sagaStore.get(o.getId()).pending()).containsExactly("RELEASE", "INVOICES", "REFUND");
            verify(messages).refundPayment(o, new BigDecimal("300.00"), "PAYMENT_TIMEOUT");
            verify(messages).orderCancelled(o, "PAYMENT_TIMEOUT", true);
        }

        @Test
        void cancelPaymentFailedWithoutReleaseAwaitsInvoicesOnly() {
            OrderEn o = order(OrderStatus.PAYMENT_FAILED);
            orchestrator.cancel(o, "PAYMENT_TIMEOUT", null, "SYSTEM", "SYSTEM", null, false);
            assertThat(sagaStore.get(o.getId()).pending()).containsExactly("INVOICES");
        }

        @ParameterizedTest
        @EnumSource(value = OrderStatus.class, names = {"PAID", "IN_PROCESSING"})
        @DisplayName("F7 / IT-SAGA-08: T17 → CancelShipments, ReleaseReservation, IssueCreditNote 100 %, RefundPayment")
        void cancelAfterPayment(OrderStatus paid) {
            OrderEn o = order(paid);
            o.setPaidGross(new BigDecimal("1000.00"));
            OrderSagaEn existing = saga(o, SagaStep.FULFILLING);

            orchestrator.cancel(o, "BUYER", null, "anna", "BUYER", null, true);

            assertThat(existing.getStep()).isEqualTo(SagaStep.COMPENSATING);
            assertThat(existing.pending()).containsExactly("SHIPMENTS", "RELEASE", "REFUND");
            verify(messages).cancelShipments(o, "BUYER");
            verify(messages).releaseReservation(o, "BUYER");
            verify(messages).issueCreditNote(o, new BigDecimal("1000.00"), "ORDER_CANCELLED", null);
            verify(messages).refundPayment(o, new BigDecimal("1000.00"), "BUYER");
        }

        @Test
        void cancelInProcessingWithoutPaymentSkipsRefund() {
            OrderEn o = order(OrderStatus.IN_PROCESSING);
            orchestrator.cancel(o, "SELLER", null, "jan", "SELLER", null, true);
            assertThat(sagaStore.get(o.getId()).pending()).containsExactly("SHIPMENTS", "RELEASE");
            verify(messages, never()).refundPayment(any(), any(), anyString());
        }

        @Test
        @DisplayName("T15 from DISPUTED: compensations owned by the dispute service, saga DONE")
        void cancelDisputed() {
            OrderEn o = order(OrderStatus.DISPUTED);
            o.setPaidGross(new BigDecimal("1000.00"));
            orchestrator.cancel(o, "DISPUTE_REFUND", null, "mod", "MODERATOR", null, true);
            assertThat(sagaStore.get(o.getId()).getStep()).isEqualTo(SagaStep.DONE);
            assertThat(commands(o)).containsExactly("statusChanged", "orderCancelled");
            verify(messages).orderCancelled(o, "DISPUTE_REFUND", true);
        }

        @ParameterizedTest
        @EnumSource(value = OrderStatus.class, names = {"SHIPPED", "DELIVERED", "COMPLETED", "CANCELLED",
                "CANCELLED_OUT_OF_STOCK"})
        @DisplayName("forbidden cancel (after pickup / terminal) → 409, nothing written")
        void forbiddenCancelIsRejected(OrderStatus from) {
            OrderEn o = order(from);
            assertThatThrownBy(() -> orchestrator.cancel(o, "BUYER", null, "anna", "BUYER", null, true))
                    .isInstanceOf(ConflictException.class);
            assertThat(o.getStatus()).isEqualTo(from);
            verifyNoInteractions(messages);
        }

        @Test
        @DisplayName("dispute refunds are not awaited by COMPENSATING, other refunds are")
        void trackRefund() {
            Set<String> pending = new LinkedHashSet<>();
            OrderSagaOrchestrator.trackRefund(pending, "dispute_refund");
            assertThat(pending).isEmpty();
            OrderSagaOrchestrator.trackRefund(pending, null);
            assertThat(pending).containsExactly("REFUND");
        }

        @Test
        @DisplayName("T12: complete → COMPLETED, saga DONE, OrderCompleted")
        void complete() {
            OrderEn o = order(OrderStatus.DELIVERED);
            orchestrator.complete(o, "SYSTEM", "auto");
            assertThat(o.getStatus()).isEqualTo(OrderStatus.COMPLETED);
            assertThat(o.getCompletedAt()).isEqualTo(NOW);
            assertThat(sagaStore.get(o.getId()).getStep()).isEqualTo(SagaStep.DONE);
            verify(messages).orderCompleted(o);
        }

        @Test
        void numbersFollowTheMonthlyPattern() {
            assertThat(orchestrator.nextOrderNumber(NOW)).isEqualTo("ZAM/2026/11/0042");
            assertThat(orchestrator.nextDisputeNumber(NOW)).isEqualTo("SPR/2026/11/0007");
        }

        @Test
        void systemDisputeWithoutDescriptionGetsEmptyText() {
            OrderEn o = order(OrderStatus.DELIVERED);
            DisputeEn d = orchestrator.newSystemDispute(o, "OTHER", null);
            assertThat(d.getDescription()).isEmpty();
            assertThat(d.getClaimGross()).isEqualByComparingTo("0");
        }
    }
}
