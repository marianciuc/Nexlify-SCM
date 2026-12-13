package com.marianciuc.nexifly.inventory.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;

import tools.jackson.databind.ObjectMapper;

/** WS-6 §5.11: the delivery status of a sales order follows the logistics events of its DIRECT shipment. */
@Tag("integration")
class DirectShipmentStatusIT extends IntegrationTestBase {

    @Autowired
    LogisticsTransferListener listener;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper json;

    UUID company = UUID.randomUUID();

    /** An own-fleet order in the given delivery status, inserted directly. */
    UUID order(String deliveryStatus) {
        UUID wh = UUID.randomUUID();
        jdbc.update("INSERT INTO warehouses (id, owner_company_id, code, name) VALUES (?, ?, ?, 'Magazyn')", wh, company,
                "W" + wh.toString().substring(0, 6).toUpperCase());
        UUID cp = UUID.randomUUID();
        jdbc.update("INSERT INTO counterparties (id, company_id, name, is_customer, is_supplier) VALUES (?, ?, 'Klient', true, false)",
                cp, company);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sales_orders (id, company_id, number, status, counterparty_id, warehouse_id, order_date,
                                          payment_term_days, delivery_mode, delivery_status)
                VALUES (?, ?, ?, 'ISSUED', ?, ?, current_date, 14, 'OWN_FLEET', ?)""", id, company,
                "ZS/T/" + id.toString().substring(0, 8), cp, wh, deliveryStatus);
        return id;
    }

    String status(UUID order) {
        return jdbc.queryForObject("SELECT delivery_status FROM sales_orders WHERE id = ?", String.class, order);
    }

    void send(String type, UUID order, UUID eventId, String kind, Map<String, Object> extra) throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("kind", kind);
        payload.put("salesOrderId", order.toString());
        payload.put("carrierCompanyId", company.toString());
        payload.putAll(extra);
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", eventId.toString());
        envelope.put("eventType", type);
        envelope.put("payload", payload);
        listener.onMessage(json.writeValueAsString(envelope));
    }

    void send(String type, UUID order) throws Exception {
        send(type, order, UUID.randomUUID(), "DIRECT", Map.of());
    }

    @Test
    void statusFollowsShipmentEvents() throws Exception {
        UUID o = order("READY");
        send("ShipmentPlanned", o, UUID.randomUUID(), "DIRECT", Map.of("shipmentNumber", "DW/2026/0001"));
        assertThat(status(o)).isEqualTo("PLANNED");
        assertThat(jdbc.queryForObject("SELECT shipment_number FROM sales_orders WHERE id = ?", String.class, o))
                .isEqualTo("DW/2026/0001");
        send("ShipmentPickedUp", o);
        assertThat(status(o)).isEqualTo("IN_TRANSIT");
        send("ShipmentDelivered", o, UUID.randomUUID(), "DIRECT", Map.of("deliveredAt", "2026-12-15T11:30:00+01:00"));
        assertThat(status(o)).isEqualTo("DELIVERED");
        assertThat(jdbc.queryForObject("SELECT delivered_at = '2026-12-15T10:30:00Z'::timestamptz FROM sales_orders "
                + "WHERE id = ?", Boolean.class, o)).isTrue();

        UUID failed = order("PLANNED");
        send("ShipmentPickedUp", failed);
        send("ShipmentDeliveryFailed", failed);
        assertThat(status(failed)).isEqualTo("FAILED");

        UUID cancelled = order("REQUESTED");
        send("ShipmentCancelled", cancelled);
        assertThat(status(cancelled)).isEqualTo("CANCELLED");
    }

    @Test
    void cancelledTripPutsThePlannedOrderBackToReady() throws Exception {
        UUID o = order("PLANNED");
        send("ShipmentUnplanned", o, UUID.randomUUID(), "DIRECT", Map.of("reason", "TRIP_CANCELLED"));
        assertThat(status(o)).isEqualTo("READY");
        send("ShipmentPlanned", o);
        assertThat(status(o)).isEqualTo("PLANNED");

        UUID transit = order("IN_TRANSIT");
        send("ShipmentUnplanned", transit);
        assertThat(status(transit)).isEqualTo("IN_TRANSIT");
    }

    @Test
    void withdrawalAnswerIsIgnoredOtherCancelsApply() throws Exception {
        UUID reRequested = order("REQUESTED");
        send("ShipmentCancelled", reRequested, UUID.randomUUID(), "DIRECT", Map.of("reason", "MODE_CHANGED"));
        assertThat(status(reRequested)).isEqualTo("REQUESTED");
        send("ShipmentCancelled", reRequested, UUID.randomUUID(), "DIRECT", Map.of("reason", "CARRIER"));
        assertThat(status(reRequested)).isEqualTo("CANCELLED");
    }

    @Test
    void lateEventsDoNotMoveBackwards() throws Exception {
        UUID o = order("DELIVERED");
        send("ShipmentPlanned", o);
        send("ShipmentPickedUp", o);
        send("ShipmentDeliveryFailed", o);
        send("ShipmentCancelled", o);
        assertThat(status(o)).isEqualTo("DELIVERED");

        UUID transit = order("IN_TRANSIT");
        send("ShipmentPlanned", transit);
        assertThat(status(transit)).isEqualTo("IN_TRANSIT");
        send("ShipmentCancelled", transit);
        assertThat(status(transit)).isEqualTo("IN_TRANSIT");

        UUID cancelled = order("CANCELLED");
        send("ShipmentPlanned", cancelled);
        send("ShipmentDelivered", cancelled);
        assertThat(status(cancelled)).isEqualTo("CANCELLED");

        UUID none = order("NONE");
        send("ShipmentPlanned", none);
        assertThat(status(none)).isEqualTo("NONE");
    }

    @Test
    void replayedEventAppliedOnce() throws Exception {
        UUID o = order("READY");
        UUID planned = UUID.randomUUID();
        send("ShipmentPlanned", o, planned, "DIRECT", Map.of("shipmentNumber", "DW/1"));
        long version = jdbc.queryForObject("SELECT version FROM sales_orders WHERE id = ?", Long.class, o);
        jdbc.update("UPDATE sales_orders SET delivery_status = 'READY', shipment_number = NULL WHERE id = ?", o);
        send("ShipmentPlanned", o, planned, "DIRECT", Map.of("shipmentNumber", "DW/1")); // same eventId
        assertThat(status(o)).isEqualTo("READY");
        assertThat(jdbc.queryForObject("SELECT version FROM sales_orders WHERE id = ?", Long.class, o))
                .isGreaterThanOrEqualTo(version);
    }

    @Test
    void anotherCarriersOrOtherKindEventsAreIgnored() throws Exception {
        UUID o = order("READY");
        Map<String, Object> foreign = Map.of("carrierCompanyId", UUID.randomUUID().toString());
        send("ShipmentPlanned", o, UUID.randomUUID(), "DIRECT", foreign);
        assertThat(status(o)).isEqualTo("READY");
        send("ShipmentPlanned", o, UUID.randomUUID(), "ORDER", Map.of());
        send("ShipmentPlanned", o, UUID.randomUUID(), null, Map.of());
        assertThat(status(o)).isEqualTo("READY");
        send("ShipmentReady", o, UUID.randomUUID(), "DIRECT", Map.of());
        assertThat(status(o)).isEqualTo("READY");
    }

    @Test
    void transferEventsStillHandled() throws Exception {
        UUID o = order("READY");
        String body = """
                {"from":"SZC1","to":"POZ1","productName":"Rękawice nitrylowe M, 100 szt.","quantity":3,"neededBy":"%s"}
                """.formatted(java.time.LocalDate.now(java.time.ZoneId.of("Europe/Warsaw")).plusDays(5));
        String created = mvc.perform(warehouse(post("/api/v1/inventory/transfers")).content(body)).andReturn()
                .getResponse().getContentAsString();
        String transferId = com.jayway.jsonpath.JsonPath.read(created, "$.id");
        send("ShipmentPlanned", o, UUID.randomUUID(), "TRANSFER", Map.of("transferId", transferId, "tripNo", "TR-9"));
        assertThat(jdbc.queryForObject("SELECT status || '/' || trip_no FROM stock_transfers WHERE id = ?::uuid",
                String.class, transferId)).isEqualTo("SCHEDULED/TR-9");
        // a TRANSFER event never touches the sales order, even with a salesOrderId in it
        assertThat(status(o)).isEqualTo("READY");
    }
}
