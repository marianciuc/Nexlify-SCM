package com.marianciuc.nexifly.orders.saga;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.orders.checkout.CheckoutService;
import com.marianciuc.nexifly.orders.support.FakeOfferCatalog;
import com.marianciuc.nexifly.orders.support.IntegrationTest;

import tools.jackson.databind.JsonNode;

/**
 * IT-SAGA (vault note 08 §12, WP-08): orchestrator on PostgreSQL with participants faked at the topic level.
 * Covers the golden path to COMPLETED (F-01 fixed), reservation failure, payment timeout with compensations,
 * reservation timeout + late StockReserved, duplicate delivery and a short delivery opening a dispute.
 */
class OrderSagaIT extends IntegrationTest {

    @Autowired
    CheckoutService checkout;
    @Autowired
    SagaTimeoutJob timeouts;
    @Autowired
    io.micrometer.core.instrument.MeterRegistry meters;

    UUID place(UUID buyer, String offerId, int qty) {
        CurrentUser user = new CurrentUser(UUID.randomUUID(), buyer, Set.of("PURCHASER"), Set.of("BUY"));
        var res = checkout.place(user, new CheckoutService.PlaceOrdersRequest("loc-main",
                List.of(new CheckoutService.LineInput(offerId, qty)), Map.of(), List.of(), false), null, "anna@test");
        assertThat(res.body().orders()).hasSize(1);
        return UUID.fromString(res.body().orders().getFirst().id());
    }

    void reserve(UUID orderId, String offerId, String warehouse, int qty) {
        emit("StockReserved", Map.of("orderId", orderId, "reservationId", UUID.randomUUID(),
                "expiresAt", clock.instant().plus(Duration.ofHours(48)),
                "allocations", List.of(Map.of("warehouseId", warehouse, "offerId", offerId, "batchNumber", "B-1",
                        "qty", qty))));
    }

    void invoice(UUID orderId, String kind, String gross) {
        emit("InvoiceIssued", Map.of("orderId", orderId, "invoiceId", UUID.randomUUID(),
                "invoiceNumber", "FV/" + kind, "kind", kind, "gross", money(gross), "dueAt", clock.instant()));
    }

    @Test
    void goldenPathReachesCompleted() {
        UUID buyer = UUID.randomUUID();
        UUID orderId = place(buyer, FakeOfferCatalog.NPK, 10);
        assertThat(orderStatus(orderId)).isEqualTo("SUBMITTED");
        assertThat(sagaStep(orderId)).isEqualTo("RESERVING");
        assertThat(outbox(orderId)).containsExactly("order-events:OrderSubmitted", "inventory-commands:ReserveStock");
        // BL-52 follow-up (vault 35 §10): line snapshots for the profit marts, additive (eventVersion stays 1)
        JsonNode submittedLine = json.readTree(jdbc.queryForObject("SELECT payload::text FROM outbox_events "
                + "WHERE aggregate_id=? AND event_type='OrderSubmitted'", String.class, orderId))
                .path("payload").path("lines").get(0);
        assertThat(submittedLine.path("categoryId").asString()).isEqualTo("agro-fertilizers");
        assertThat(submittedLine.path("unit").asString()).isEqualTo("worek");
        assertThat(submittedLine.path("commissionRatePct").asDouble()).isEqualTo(3.0);
        assertThat(submittedLine.path("commissionNet").path("amount").asString()).isEqualTo("26.70");
        assertThat(submittedLine.path("unitCostEstimateNet").path("amount").asString()).isEqualTo("62.00");

        reserve(orderId, FakeOfferCatalog.NPK, "wh-agro", 10);
        assertThat(orderStatus(orderId)).isEqualTo("RESERVED");
        assertThat(sagaStep(orderId)).isEqualTo("INVOICING");
        assertThat(outbox(orderId)).endsWith("order-events:OrderStatusChanged", "billing-commands:IssueInvoices");

        invoice(orderId, "GOODS", "1094.70");
        assertThat(orderStatus(orderId)).isEqualTo("RESERVED");
        invoice(orderId, "COMMISSION", "10.00"); // not awaited by the saga
        assertThat(orderStatus(orderId)).isEqualTo("RESERVED");
        invoice(orderId, "TRANSPORT", "733.41");
        assertThat(orderStatus(orderId)).isEqualTo("AWAITING_PAYMENT");
        assertThat(sagaStep(orderId)).isEqualTo("AWAITING_PAYMENT");

        UUID goodsInvoice = jdbc.queryForObject("SELECT invoice_id FROM orders.order_invoices WHERE order_id=? AND kind='GOODS'",
                UUID.class, orderId);
        emit("PaymentReceived", Map.of("orderId", orderId, "invoiceId", goodsInvoice, "paymentId", UUID.randomUUID(),
                "method", "STRIPE", "amount", money("500.00"), "invoicePaid", money("500.00"),
                "invoiceBalance", money("594.70")));
        assertThat(orderStatus(orderId)).isEqualTo("AWAITING_PAYMENT"); // partial payments do not move the FSM
        assertThat(jdbc.queryForObject("SELECT paid_gross FROM orders.orders WHERE id=?", String.class, orderId))
                .isEqualTo("500.00");

        emit("OrderPaymentCompleted", Map.of("orderId", orderId, "paidTotal", money("1828.11"),
                "completedAt", clock.instant()));
        assertThat(orderStatus(orderId)).isEqualTo("IN_PROCESSING");
        assertThat(sagaStep(orderId)).isEqualTo("FULFILLING");
        assertThat(outbox(orderId)).contains("inventory-commands:ConfirmReservation", "logistics-commands:CreateShipments");
        assertThat(jdbc.queryForList("SELECT to_status FROM orders.order_status_history WHERE order_id=? ORDER BY changed_at, to_status",
                String.class, orderId)).contains("PAID", "IN_PROCESSING");
        String createShipments = jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE aggregate_id=? AND event_type='CreateShipments'",
                String.class, orderId);
        assertThat(createShipments.replace(" ", "")).contains("\"warehouseId\":\"wh-agro\"").contains("\"offerId\":\"offer-npk\"");

        UUID shipment = UUID.randomUUID();
        emit("ShipmentsCreated", Map.of("orderId", orderId, "shipments",
                List.of(Map.of("shipmentId", shipment, "shipmentNumber", "DST/1", "warehouseId", "wh-agro"))));
        emit("ShipmentPlanned", Map.of("orderId", orderId, "shipmentId", shipment, "tripId", UUID.randomUUID(),
                "tripNumber", "TR-0412", "pickupEta", clock.instant(), "deliveryEta", clock.instant()));
        assertThat(orderStatus(orderId)).isEqualTo("IN_PROCESSING");
        emit("ShipmentPickedUp", Map.of("orderId", orderId, "shipmentId", shipment, "pickedUpAt", clock.instant()));
        assertThat(orderStatus(orderId)).isEqualTo("SHIPPED");
        assertThat(sagaStep(orderId)).isEqualTo("IN_DELIVERY");
        assertThat(outbox(orderId)).contains("inventory-commands:ConsumeStock");

        emit("ShipmentDelivered", Map.of("orderId", orderId, "shipmentId", shipment, "deliveredAt", clock.instant(),
                "podId", "POD-1", "inFull", true, "withinWindow", true));
        assertThat(orderStatus(orderId)).isEqualTo("DELIVERED");
        assertThat(sagaStep(orderId)).isEqualTo("CLOSING");

        clock.advance(Duration.ofHours(73));
        timeouts.runOnce();
        assertThat(orderStatus(orderId)).isEqualTo("COMPLETED");
        assertThat(sagaStep(orderId)).isEqualTo("DONE");
        assertThat(outbox(orderId)).last().isEqualTo("order-events:OrderCompleted");
    }

    @Test
    void reservationFailureCancelsOutOfStock() {
        UUID orderId = place(UUID.randomUUID(), FakeOfferCatalog.PASZA, 5);
        emit("StockReservationFailed", Map.of("orderId", orderId,
                "missing", List.of(Map.of("offerId", FakeOfferCatalog.PASZA, "requested", 5, "available", 2))));
        assertThat(orderStatus(orderId)).isEqualTo("CANCELLED_OUT_OF_STOCK");
        assertThat(sagaStep(orderId)).isEqualTo("DONE");
        assertThat(outbox(orderId)).endsWith("order-events:OrderStatusChanged", "order-events:OrderCancelled");
        assertThat(outbox(orderId)).doesNotContain("inventory-commands:ReleaseReservation");
    }

    @Test
    void paymentTimeoutCompensates() {
        UUID orderId = place(UUID.randomUUID(), FakeOfferCatalog.NPK, 2);
        reserve(orderId, FakeOfferCatalog.NPK, "wh-agro", 2);
        invoice(orderId, "GOODS", "218.94");
        invoice(orderId, "TRANSPORT", "733.41");
        assertThat(orderStatus(orderId)).isEqualTo("AWAITING_PAYMENT");
        UUID goodsInvoice = jdbc.queryForObject("SELECT invoice_id FROM orders.order_invoices WHERE order_id=? AND kind='GOODS'",
                UUID.class, orderId);
        emit("PaymentReceived", Map.of("orderId", orderId, "invoiceId", goodsInvoice, "paymentId", UUID.randomUUID(),
                "amount", money("100.00"), "invoicePaid", money("100.00"), "invoiceBalance", money("118.94")));

        clock.advance(Duration.ofHours(23));
        timeouts.runOnce();
        assertThat(orderStatus(orderId)).isEqualTo("AWAITING_PAYMENT"); // window = 24 h for tier C (R8 default)

        double before = timeoutCount("AWAITING_PAYMENT");
        clock.advance(Duration.ofHours(2));
        timeouts.runOnce();
        assertThat(orderStatus(orderId)).isEqualTo("CANCELLED");
        assertThat(sagaStep(orderId)).isEqualTo("COMPENSATING");
        assertThat(timeoutCount("AWAITING_PAYMENT")).isEqualTo(before + 1); // feeds alert A6 (note 20)
        assertThat(outbox(orderId)).contains("inventory-commands:ReleaseReservation", "billing-commands:CancelInvoices",
                "billing-commands:RefundPayment", "order-events:OrderCancelled");
        assertThat(jdbc.queryForObject("SELECT cancel_reason FROM orders.orders WHERE id=?", String.class, orderId))
                .isEqualTo("PAYMENT_TIMEOUT");

        emit("StockReservationReleased", Map.of("orderId", orderId, "reason", "PAYMENT_TIMEOUT"));
        emit("InvoiceCancelled", Map.of("orderId", orderId, "invoiceId", goodsInvoice));
        assertThat(sagaStep(orderId)).isEqualTo("COMPENSATING");
        emit("RefundCompleted", Map.of("orderId", orderId, "amount", money("100.00")));
        assertThat(sagaStep(orderId)).isEqualTo("DONE");
    }

    /**
     * ED-03-006: the buyer paid in time, but PaymentReceived / OrderPaymentCompleted reach orders after the timeout. The
     * saga knows of no money, so it sends only CancelInvoices; billing owns the payments and refunds on that command
     * (OrderCancellationIntegrationTest.cancelInvoicesAloneRefundsAPaymentOrdersNeverSaw). Late events revive nothing.
     */
    @Test
    void paymentEventsDelayedPastTheTimeoutLeaveTheRefundToCancelInvoices() {
        UUID orderId = place(UUID.randomUUID(), FakeOfferCatalog.NPK, 2);
        reserve(orderId, FakeOfferCatalog.NPK, "wh-agro", 2);
        invoice(orderId, "GOODS", "218.94");
        invoice(orderId, "TRANSPORT", "733.41");
        UUID goodsInvoice = jdbc.queryForObject("SELECT invoice_id FROM orders.order_invoices WHERE order_id=? AND kind='GOODS'",
                UUID.class, orderId);

        clock.advance(Duration.ofHours(25));
        timeouts.runOnce();
        assertThat(orderStatus(orderId)).isEqualTo("CANCELLED");
        assertThat(outbox(orderId)).contains("billing-commands:CancelInvoices")
                .doesNotContain("billing-commands:RefundPayment");

        List<String> before = outbox(orderId);
        emit("PaymentReceived", Map.of("orderId", orderId, "invoiceId", goodsInvoice, "paymentId", UUID.randomUUID(),
                "amount", money("218.94"), "invoicePaid", money("218.94"), "invoiceBalance", money("0.00")));
        emit("OrderPaymentCompleted", Map.of("orderId", orderId, "paidTotal", money("952.35"), "completedAt", clock.instant()));
        assertThat(orderStatus(orderId)).isEqualTo("CANCELLED");
        assertThat(outbox(orderId)).isEqualTo(before); // neither a second command nor a revived order

        emit("StockReservationReleased", Map.of("orderId", orderId, "reason", "PAYMENT_TIMEOUT"));
        emit("RefundCompleted", Map.of("orderId", orderId, "amount", money("952.35")));
        emit("InvoiceCancelled", Map.of("orderId", orderId, "invoiceId", goodsInvoice, "invoiceStatus", "CORRECTED"));
        assertThat(sagaStep(orderId)).isEqualTo("DONE");
    }

    @Test
    void reservationTimeoutRetriesThenCancelsAndLateReservationIsReleased() {
        UUID orderId = place(UUID.randomUUID(), FakeOfferCatalog.NPK, 1);
        for (int i = 0; i < 3; i++) {
            clock.advance(Duration.ofMinutes(6));
            timeouts.runOnce();
            assertThat(orderStatus(orderId)).isEqualTo("SUBMITTED");
        }
        assertThat(outbox(orderId).stream().filter("inventory-commands:ReserveStock"::equals)).hasSize(4);
        clock.advance(Duration.ofMinutes(6));
        timeouts.runOnce();
        assertThat(orderStatus(orderId)).isEqualTo("CANCELLED");
        assertThat(outbox(orderId)).contains("inventory-commands:ReleaseReservation");

        reserve(orderId, FakeOfferCatalog.NPK, "wh-agro", 1); // F9: reservation arrives after the cancel
        assertThat(orderStatus(orderId)).isEqualTo("CANCELLED");
        assertThat(outbox(orderId).stream().filter("inventory-commands:ReleaseReservation"::equals)).hasSize(2);
    }

    @Test
    void duplicateEventIsProcessedOnce() {
        UUID orderId = place(UUID.randomUUID(), FakeOfferCatalog.NPK, 1);
        UUID eventId = UUID.randomUUID();
        Map<String, Object> payload = Map.of("orderId", orderId, "reservationId", UUID.randomUUID(),
                "expiresAt", clock.instant(), "allocations", List.of());
        assertThat(emitWithId(eventId, "StockReserved", payload)).isTrue();
        int size = outbox(orderId).size();
        assertThat(emitWithId(eventId, "StockReserved", payload)).isFalse();
        assertThat(outbox(orderId)).hasSize(size);
        assertThat(emit("SomethingUnknown", Map.of("orderId", orderId)) ).isNotNull();
        assertThat(orderStatus(orderId)).isEqualTo("RESERVED");
    }

    @Test
    void shortDeliveryOpensSystemDispute() {
        UUID orderId = place(UUID.randomUUID(), FakeOfferCatalog.NPK, 3);
        reserve(orderId, FakeOfferCatalog.NPK, "wh-agro", 3);
        invoice(orderId, "GOODS", "328.41");
        invoice(orderId, "TRANSPORT", "733.41");
        emit("OrderPaymentCompleted", Map.of("orderId", orderId, "paidTotal", money("1061.82")));
        UUID shipment = UUID.randomUUID();
        emit("ShipmentsCreated", Map.of("orderId", orderId, "shipments", List.of(Map.of("shipmentId", shipment, "warehouseId", "wh-agro"))));
        emit("ShipmentPickedUp", Map.of("orderId", orderId, "shipmentId", shipment));
        emit("ShipmentDelivered", Map.of("orderId", orderId, "shipmentId", shipment, "inFull", false, "withinWindow", true,
                "shortages", List.of(Map.of("offerId", FakeOfferCatalog.NPK, "qty", 1))));
        assertThat(orderStatus(orderId)).isEqualTo("DISPUTED");
        assertThat(jdbc.queryForObject("SELECT opened_by FROM orders.disputes WHERE order_id=?", String.class, orderId))
                .isEqualTo("SYSTEM");
        assertThat(outbox(orderId)).contains("order-events:OrderDisputed");
    }

    // ------------------------------------------------------------------ RfqAwarded → orders (flow 43, F-02)

    @Test
    void rfqAwardV2CreatesOneOrderWithBidPricesIdempotently() {
        UUID buyer = UUID.randomUUID();
        UUID rfqId = UUID.randomUUID();
        UUID awardId = UUID.randomUUID();
        Map<String, Object> payload = Map.of("rfqId", rfqId, "rfqNumber", "ZO/2026/11/0018", "awardId", awardId,
                "bidId", UUID.randomUUID(), "buyerCompanyId", buyer, "sellerCompanyId", FakeOfferCatalog.AGRO,
                "deliveryLocationId", "loc-main", "requiredBy", "2026-12-12",
                "deliveryPriceNet", money("297.15"),
                "lines", List.of(Map.of("offerId", FakeOfferCatalog.NPK, "name", "Nawóz NPK", "unit", "worek",
                        "sku", "AP-NPK-25", "gtin", "5901234000017",
                        "qty", 400, "unitPriceNet", money("17.00"), "vatRate", 23)));
        emit("RfqAwarded", payload);
        emit("RfqAwarded", payload); // redelivery with a new eventId: no second order
        List<UUID> ids = jdbc.queryForList("SELECT id FROM orders.orders WHERE rfq_id = ?", UUID.class, rfqId);
        assertThat(ids).hasSize(1);
        UUID orderId = ids.getFirst();
        assertThat(orderStatus(orderId)).isEqualTo("SUBMITTED");
        assertThat(sagaStep(orderId)).isEqualTo("RESERVING");
        Map<String, Object> row = jdbc.queryForMap("SELECT source, goods_net::text g, delivery_price_net::text d, "
                + "rfq_award_id, delivery_quote_id FROM orders.orders WHERE id=?", orderId);
        assertThat(row.get("source")).isEqualTo("RFQ");
        assertThat(row.get("g")).isEqualTo("6800.00"); // 400 × 17.00 from the bid, not the catalog 85/89
        assertThat(row.get("d")).isEqualTo("297.15");
        assertThat(row.get("rfq_award_id")).isEqualTo(awardId);
        assertThat(row.get("delivery_quote_id")).isNull();
        assertThat(jdbc.queryForObject("SELECT price_source FROM orders.order_lines WHERE order_id=?", String.class, orderId))
                .isEqualTo("przetarg");
        // GTIN from the event (master product), never the seller SKU
        assertThat(jdbc.queryForObject("SELECT gtin FROM orders.order_lines WHERE order_id=?", String.class, orderId))
                .isEqualTo("5901234000017");
        assertThat(outbox(orderId)).containsExactly("order-events:OrderSubmitted", "inventory-commands:ReserveStock");
        assertThat(jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE aggregate_id=? AND event_type='OrderSubmitted'",
                String.class, orderId).replace(" ", "")).contains("\"rfqAwardId\":\"" + awardId + "\"");
    }

    @Test
    void rfqAwardsArrayCreatesOrderPerSellerIdempotentByRfqAndSeller() {
        UUID buyer = UUID.randomUUID();
        UUID rfqId = UUID.randomUUID();
        Map<String, Object> payload = Map.of("rfqId", rfqId, "rfqNumber", "ZO/2026/11/0019", "buyerCompanyId", buyer,
                "deliveryLocationId", "loc-main", "awards", List.of(
                        Map.of("sellerCompanyId", FakeOfferCatalog.AGRO, "bidId", UUID.randomUUID(),
                                "lines", List.of(Map.of("offerId", FakeOfferCatalog.NPK, "qty", 2, "unitPriceNet", "80.00"))),
                        Map.of("sellerCompanyId", FakeOfferCatalog.MEGA, "bidId", UUID.randomUUID(),
                                "lines", List.of(Map.of("offerId", FakeOfferCatalog.FOLIA, "qty", 6, "unitPriceNet", "40.00")))));
        emit("RfqAwarded", payload);
        emit("RfqAwarded", payload);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.orders WHERE rfq_id=?", Integer.class, rfqId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(DISTINCT checkout_group_id) FROM orders.orders WHERE rfq_id=?",
                Integer.class, rfqId)).isEqualTo(1);
        // no GTIN in the event → the catalog GTIN of the offer's master product
        assertThat(jdbc.queryForList("SELECT l.gtin FROM orders.order_lines l JOIN orders.orders o ON o.id = l.order_id "
                + "WHERE o.rfq_id=? ORDER BY l.gtin", String.class, rfqId)).containsExactly("5901234000011", "5901234000035");
        // no agreed delivery price → fresh quote (fallback tariff), quote id stored
        assertThat(jdbc.queryForList("SELECT delivery_quote_id FROM orders.orders WHERE rfq_id=?", String.class, rfqId))
                .doesNotContainNull();
    }

    private double timeoutCount(String step) {
        var c = meters.find("saga.timeouts").tag("step", step).counter();
        return c == null ? 0 : c.count();
    }
}
