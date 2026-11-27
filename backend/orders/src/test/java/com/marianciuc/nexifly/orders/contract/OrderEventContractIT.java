package com.marianciuc.nexifly.orders.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.orders.checkout.CheckoutService;
import com.marianciuc.nexifly.orders.saga.SagaTimeoutJob;
import com.marianciuc.nexifly.orders.support.FakeOfferCatalog;
import com.marianciuc.nexifly.orders.support.IntegrationTest;

import tools.jackson.databind.JsonNode;

/**
 * CT-ORD (vault note 16 §1.3, §2; BL-42): every message orders writes to the outbox on {@code order-events},
 * {@code inventory-commands}, {@code billing-commands} and {@code logistics-commands} satisfies the producer
 * contract in {@code docs/contracts/events/*.md} (required fields present and not null, nested required fields of
 * objects and array elements). Drives the golden path, an out-of-stock cancellation and a payment timeout with
 * compensations, then checks every outbox row of those orders.
 */
class OrderEventContractIT extends IntegrationTest {

    static final String[] FILES = {"order-events.md", "inventory-commands.md", "billing-commands.md",
            "logistics-commands.md"};

    @Autowired
    CheckoutService checkout;
    @Autowired
    SagaTimeoutJob timeouts;

    @Test
    void outboxMessagesOfOrdersMatchTheContracts() {
        var catalog = EventContractCatalog.load(EventContractCatalogTest.DOCS, FILES);
        List<UUID> orders = List.of(goldenPath(), outOfStock(), paymentTimeout());

        List<String> violations = new ArrayList<>();
        List<String> checked = new ArrayList<>();
        for (UUID orderId : orders) {
            for (Map<String, Object> row : jdbc.queryForList("SELECT topic, event_type, payload::text AS envelope "
                    + "FROM outbox_events WHERE aggregate_id = ? ORDER BY seq", orderId)) {
                String type = (String) row.get("event_type");
                JsonNode envelope = json.readTree((String) row.get("envelope"));
                var spec = catalog.contracts().get(type);
                if (spec == null) {
                    violations.add(row.get("topic") + ":" + type + " has no contract in docs/contracts/events");
                    continue;
                }
                checked.add(type);
                EventContractCatalog.violations(type, spec, envelope.path("payload"))
                        .forEach(v -> violations.add(row.get("topic") + ":" + v));
            }
        }
        assertThat(checked).contains("OrderSubmitted", "ReserveStock", "OrderStatusChanged", "IssueInvoices",
                "ConfirmReservation", "CreateShipments", "ConsumeStock", "OrderCompleted", "OrderCancelled",
                "ReleaseReservation", "CancelInvoices", "RefundPayment");
        assertThat(violations).isEmpty();
    }

    private UUID place(String offerId, int qty) {
        CurrentUser user = new CurrentUser(UUID.randomUUID(), UUID.randomUUID(), Set.of("PURCHASER"), Set.of("BUY"));
        var res = checkout.place(user, new CheckoutService.PlaceOrdersRequest("loc-main",
                List.of(new CheckoutService.LineInput(offerId, qty)), Map.of(), List.of(), false), null, "ct@test");
        return UUID.fromString(res.body().orders().getFirst().id());
    }

    private void reserve(UUID orderId, String offerId, int qty) {
        emit("StockReserved", Map.of("orderId", orderId, "reservationId", UUID.randomUUID(),
                "expiresAt", clock.instant().plus(Duration.ofHours(48)),
                "allocations", List.of(Map.of("warehouseId", "wh-agro", "offerId", offerId, "batchNumber", "B-1",
                        "qty", qty))));
    }

    private void invoice(UUID orderId, String kind, String gross) {
        emit("InvoiceIssued", Map.of("orderId", orderId, "invoiceId", UUID.randomUUID(),
                "invoiceNumber", "FV/" + kind, "kind", kind, "gross", money(gross), "dueAt", clock.instant()));
    }

    private UUID goodsInvoice(UUID orderId) {
        return jdbc.queryForObject("SELECT invoice_id FROM orders.order_invoices WHERE order_id=? AND kind='GOODS'",
                UUID.class, orderId);
    }

    private UUID goldenPath() {
        UUID orderId = place(FakeOfferCatalog.NPK, 10);
        reserve(orderId, FakeOfferCatalog.NPK, 10);
        invoice(orderId, "GOODS", "1094.70");
        invoice(orderId, "TRANSPORT", "733.41");
        emit("OrderPaymentCompleted", Map.of("orderId", orderId, "paidTotal", money("1828.11"),
                "completedAt", clock.instant()));
        UUID shipment = UUID.randomUUID();
        emit("ShipmentsCreated", Map.of("orderId", orderId, "shipments",
                List.of(Map.of("shipmentId", shipment, "shipmentNumber", "DST/1", "warehouseId", "wh-agro"))));
        emit("ShipmentPickedUp", Map.of("orderId", orderId, "shipmentId", shipment, "pickedUpAt", clock.instant()));
        emit("ShipmentDelivered", Map.of("orderId", orderId, "shipmentId", shipment, "deliveredAt", clock.instant(),
                "podId", "POD-1", "inFull", true, "withinWindow", true));
        clock.advance(Duration.ofHours(73));
        timeouts.runOnce();
        assertThat(orderStatus(orderId)).isEqualTo("COMPLETED");
        return orderId;
    }

    private UUID outOfStock() {
        UUID orderId = place(FakeOfferCatalog.PASZA, 5);
        emit("StockReservationFailed", Map.of("orderId", orderId,
                "missing", List.of(Map.of("offerId", FakeOfferCatalog.PASZA, "requested", 5, "available", 2))));
        assertThat(orderStatus(orderId)).isEqualTo("CANCELLED_OUT_OF_STOCK");
        return orderId;
    }

    private UUID paymentTimeout() {
        UUID orderId = place(FakeOfferCatalog.NPK, 2);
        reserve(orderId, FakeOfferCatalog.NPK, 2);
        invoice(orderId, "GOODS", "218.94");
        invoice(orderId, "TRANSPORT", "733.41");
        emit("PaymentReceived", Map.of("orderId", orderId, "invoiceId", goodsInvoice(orderId),
                "paymentId", UUID.randomUUID(), "amount", money("100.00"), "invoicePaid", money("100.00"),
                "invoiceBalance", money("118.94")));
        clock.advance(Duration.ofHours(25));
        timeouts.runOnce();
        assertThat(orderStatus(orderId)).isEqualTo("CANCELLED");
        return orderId;
    }
}
