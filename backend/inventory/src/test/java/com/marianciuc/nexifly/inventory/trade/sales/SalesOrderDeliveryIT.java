package com.marianciuc.nexifly.inventory.trade.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.marianciuc.nexifly.inventory.trade.TradeEventSchema;
import com.marianciuc.nexifly.inventory.transfer.LogisticsTransferListener;

import tools.jackson.databind.JsonNode;

/** WS-6 §5.11: own-fleet delivery of a sales order, the TRANSPORT gate and the DirectDelivery* events. */
@Tag("integration")
class SalesOrderDeliveryIT extends SalesIssueItBase {

    static final String OWN = """
            {"mode":"OWN_FLEET","street":"ul. Długa 5","postalCode":"31-147","city":"Kraków","lat":50.0647,"lng":19.945,
             "date":"2026-12-15","note":"Rampa B"}""";

    void transport() {
        jdbc.update("""
                INSERT INTO company_entitlements (company_id, plan, modules, features, max_warehouses, max_users,
                                                  max_documents_per_month, version, updated_at)
                VALUES (?, 'MAGAZYN', 'TRANSPORT', '', 3, 3, NULL, 1, now())
                ON CONFLICT (company_id) DO UPDATE SET modules = 'TRANSPORT'""", company);
    }

    String withDelivery(String deliveryJson, String... lines) {
        String b = body(lines);
        return deliveryJson == null ? b : b.substring(0, b.length() - 1) + ",\"delivery\":" + deliveryJson + "}";
    }

    String ownDraft(String product) throws Exception {
        transport();
        String res = create(withDelivery(OWN, line(product, 10))).andExpect(status().isCreated()).andReturn()
                .getResponse().getContentAsString();
        return json.readTree(res).get("id").asString();
    }

    String product() throws Exception {
        String p = product("DLV-" + UUID.randomUUID().toString().substring(0, 6), "10.00");
        batch(p, 100, "B1", null, "1.00");
        return p;
    }

    /** Payloads of the delivery events of the order, oldest first, with their types. */
    List<String> deliveryEvents(String order) {
        return jdbc.queryForList("SELECT event_type FROM outbox_events WHERE aggregate_id = ?::uuid "
                + "AND event_type LIKE 'DirectDelivery%' ORDER BY seq", String.class, order);
    }

    JsonNode deliveryEvent(String order, String type) throws Exception {
        return json.readTree(jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE aggregate_id = ?::uuid "
                + "AND event_type = ? ORDER BY seq DESC LIMIT 1", String.class, order, type));
    }

    String deliveryStatus(String order) {
        return jdbc.queryForObject("SELECT delivery_status FROM sales_orders WHERE id = ?::uuid", String.class, order);
    }

    @Test
    void pickupIsDefaultAndNoEvent() throws Exception {
        String p = product();
        String order = draft(line(p, 5));
        get(order, SALES).andExpect(jsonPath("$.delivery.mode").value("PICKUP"))
                .andExpect(jsonPath("$.delivery.status").value("NONE"))
                .andExpect(jsonPath("$.delivery.windowFrom").value("08:00"))
                .andExpect(jsonPath("$.delivery.windowTo").value("16:00"))
                .andExpect(jsonPath("$.delivery.shipmentNumber").doesNotExist());
        verb(order, "confirm").andExpect(status().isOk()).andExpect(jsonPath("$.delivery.status").value("NONE"));
        assertThat(deliveryEvents(order)).isEmpty();
    }

    @Test
    void ownFleetWithoutTransportIs402() throws Exception {
        String p = product();
        create(withDelivery(OWN, line(p, 5))).andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("MODULE_NOT_ENABLED"));
    }

    @Test
    void confirmWithoutCoordinatesIs422() throws Exception {
        String p = product();
        transport();
        String order = created(SO, withDelivery("{\"mode\":\"OWN_FLEET\",\"street\":\"ul. Długa 5\",\"city\":\"Kraków\"}",
                line(p, 5)));
        verb(order, "confirm").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("DELIVERY_ADDRESS_REQUIRED"))
                .andExpect(jsonPath("$.errors[*].field").value(org.hamcrest.Matchers.hasItems("delivery.lat",
                        "delivery.lng", "delivery.postalCode")));
        assertThat(orderStatus(order)).isEqualTo("DRAFT");
        assertThat(deliveryEvents(order)).isEmpty();
    }

    @Test
    void confirmPublishesRequested() throws Exception {
        String p = product();
        String order = ownDraft(p);
        verb(order, "confirm").andExpect(status().isOk()).andExpect(jsonPath("$.delivery.status").value("REQUESTED"))
                .andExpect(jsonPath("$.delivery.windowFrom").value("08:00"));
        assertThat(deliveryEvents(order)).containsExactly("DirectDeliveryRequested");
        JsonNode envelope = deliveryEvent(order, "DirectDeliveryRequested");
        assertThat(envelope.get("tenantId").asString()).isEqualTo(company.toString());
        assertThat(envelope.get("aggregateType").asString()).isEqualTo("SalesOrder");
        JsonNode e = envelope.get("payload");
        assertThat(e.get("salesOrderId").asString()).isEqualTo(order);
        assertThat(e.get("number").asString()).startsWith("ZS/");
        assertThat(e.get("companyId").asString()).isEqualTo(company.toString());
        assertThat(e.get("warehouseId").asString()).isEqualTo(wh);
        assertThat(e.get("receiverName").asString()).isEqualTo("Klient");
        assertThat(e.get("street").asString()).isEqualTo("ul. Długa 5");
        assertThat(e.get("postalCode").asString()).isEqualTo("31-147");
        assertThat(e.get("city").asString()).isEqualTo("Kraków");
        assertThat(e.get("lat").asDouble()).isEqualTo(50.0647);
        assertThat(e.get("lng").asDouble()).isEqualTo(19.945);
        assertThat(e.get("date").asString()).isEqualTo("2026-12-15");
        assertThat(e.get("windowFrom").asString()).isEqualTo("08:00");
        assertThat(e.get("windowTo").asString()).isEqualTo("16:00");
        assertThat(e.get("note").asString()).isEqualTo("Rampa B");
        assertThat(e.get("lines")).hasSize(1);
        assertThat(e.get("lines").get(0).get("productId").asString()).isEqualTo(p);
        assertThat(e.get("lines").get(0).get("quantity").asInt()).isEqualTo(10);
        assertThat(TradeEventSchema.load().validate("DirectDeliveryRequested", e)).isEmpty();
    }

    @Test
    void fullIssuePublishesReady() throws Exception {
        String p = product();
        String order = ownDraft(p);
        verb(order, "confirm").andExpect(status().isOk());
        String doc = issued(order);
        postDraft(doc, 4); // partial
        assertThat(orderStatus(order)).isEqualTo("PARTIALLY_ISSUED");
        assertThat(deliveryStatus(order)).isEqualTo("REQUESTED");
        assertThat(deliveryEvents(order)).containsExactly("DirectDeliveryRequested");

        String rest = issued(order);
        postDraft(rest, 6);
        assertThat(orderStatus(order)).isEqualTo("ISSUED");
        assertThat(deliveryStatus(order)).isEqualTo("READY");
        assertThat(deliveryEvents(order)).containsExactly("DirectDeliveryRequested", "DirectDeliveryReady");
        JsonNode ready = deliveryEvent(order, "DirectDeliveryReady");
        assertThat(ready.get("tenantId").asString()).isEqualTo(company.toString());
        assertThat(TradeEventSchema.load().validate("DirectDeliveryReady", ready.get("payload"))).isEmpty();
        assertThat(ready.get("payload").get("warehouseId").asString()).isEqualTo(wh);
    }

    @Test
    void cancelBeforePickupPublishesCancelled() throws Exception {
        String p = product();
        String order = ownDraft(p);
        verb(order, "confirm").andExpect(status().isOk());
        verb(order, "cancel").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.delivery.status").value("CANCELLED"));
        assertThat(deliveryEvents(order)).containsExactly("DirectDeliveryRequested", "DirectDeliveryCancelled");
        JsonNode c = deliveryEvent(order, "DirectDeliveryCancelled");
        assertThat(c.get("payload").get("reason").asString()).isEqualTo("ORDER_CANCELLED");
        assertThat(TradeEventSchema.load().validate("DirectDeliveryCancelled", c.get("payload"))).isEmpty();
    }

    @Test
    void cancelOfADraftOrAPickupOrderSendsNothing() throws Exception {
        String p = product();
        String own = ownDraft(p);
        verb(own, "cancel").andExpect(status().isOk());
        String pickup = confirmed(line(p, 1));
        verb(pickup, "cancel").andExpect(status().isOk());
        assertThat(deliveryEvents(own)).isEmpty();
        assertThat(deliveryEvents(pickup)).isEmpty();
    }

    @Test
    void cancelAfterPickupIs409Locked() throws Exception {
        String p = product();
        String order = ownDraft(p);
        verb(order, "confirm").andExpect(status().isOk());
        for (String s : List.of("IN_TRANSIT", "DELIVERED")) {
            jdbc.update("UPDATE sales_orders SET delivery_status = ? WHERE id = ?::uuid", s, order);
            verb(order, "cancel").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("SALES_ORDER_DELIVERY_LOCKED"));
            mvc.perform(as(put(SO + "/" + order + "/delivery"), company, SALES, "").content("{\"mode\":\"PICKUP\"}"))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SALES_ORDER_DELIVERY_LOCKED"));
        }
        assertThat(orderStatus(order)).isEqualTo("CONFIRMED");
        assertThat(deliveryEvents(order)).containsExactly("DirectDeliveryRequested");
    }

    @Test
    void modeChangeToPickupCancels() throws Exception {
        String p = product();
        String order = ownDraft(p);
        verb(order, "confirm").andExpect(status().isOk());
        mvc.perform(as(put(SO + "/" + order + "/delivery"), company, SALES, "").content("{\"mode\":\"PICKUP\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.delivery.mode").value("PICKUP"))
                .andExpect(jsonPath("$.delivery.status").value("CANCELLED"))
                .andExpect(jsonPath("$.delivery.street").doesNotExist());
        assertThat(deliveryEvents(order)).containsExactly("DirectDeliveryRequested", "DirectDeliveryCancelled");
        assertThat(deliveryEvent(order, "DirectDeliveryCancelled").get("payload").get("reason").asString())
                .isEqualTo("MODE_CHANGED");
        // a second switch is a no-op: nothing more is sent
        mvc.perform(as(put(SO + "/" + order + "/delivery"), company, SALES, "").content("{\"mode\":\"PICKUP\"}"))
                .andExpect(status().isOk());
        assertThat(deliveryEvents(order)).hasSize(2);
    }

    @Autowired
    LogisticsTransferListener logisticsEvents;

    /** A logistics event of the order's DIRECT shipment, as logistic publishes it. */
    void shipmentEvent(String order, String type, String reason) throws Exception {
        java.util.Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("kind", "DIRECT");
        payload.put("salesOrderId", order);
        payload.put("carrierCompanyId", company.toString());
        payload.put("shipmentNumber", "DW/2026/0042");
        if (reason != null) {
            payload.put("reason", reason);
        }
        logisticsEvents.onMessage(json.writeValueAsString(java.util.Map.of("eventId", UUID.randomUUID().toString(),
                "eventType", type, "payload", payload)));
    }

    @Test
    void lateShipmentCancelledDoesNotOverrideAReRequestedDelivery() throws Exception {
        String p = product();
        String order = ownDraft(p);
        verb(order, "confirm").andExpect(status().isOk());
        // 1. withdraw (PICKUP), 2. ask again (OWN_FLEET) before logistic's answer to the withdrawal arrives
        mvc.perform(as(put(SO + "/" + order + "/delivery"), company, SALES, "").content("{\"mode\":\"PICKUP\"}"))
                .andExpect(status().isOk());
        mvc.perform(as(put(SO + "/" + order + "/delivery"), company, SALES, "").content(OWN)).andExpect(status().isOk())
                .andExpect(jsonPath("$.delivery.status").value("REQUESTED"));
        assertThat(deliveryEvents(order)).containsExactly("DirectDeliveryRequested", "DirectDeliveryCancelled",
                "DirectDeliveryRequested");
        // 3. logistic cancelled and re-opened the shipment; its ShipmentCancelled for the withdrawal arrives last
        shipmentEvent(order, "ShipmentCancelled", "MODE_CHANGED");
        assertThat(deliveryStatus(order)).isEqualTo("REQUESTED");
        // 4. the live shipment still moves the order
        shipmentEvent(order, "ShipmentPlanned", null);
        shipmentEvent(order, "ShipmentPickedUp", null);
        shipmentEvent(order, "ShipmentDelivered", null);
        assertThat(deliveryStatus(order)).isEqualTo("DELIVERED");
    }

    @Test
    void lateShipmentCancelledOfAnOrderCancelDoesNotReviveIt() throws Exception {
        String p = product();
        String order = ownDraft(p);
        verb(order, "confirm").andExpect(status().isOk());
        verb(order, "cancel").andExpect(status().isOk());
        shipmentEvent(order, "ShipmentCancelled", "ORDER_CANCELLED");
        assertThat(deliveryStatus(order)).isEqualTo("CANCELLED");
    }

    @Test
    void pickupAfterAFailedDeliveryWithdrawsTheShipment() throws Exception {
        String p = product();
        String order = ownDraft(p);
        verb(order, "confirm").andExpect(status().isOk());
        jdbc.update("UPDATE sales_orders SET delivery_status = 'FAILED' WHERE id = ?::uuid", order);
        mvc.perform(as(put(SO + "/" + order + "/delivery"), company, SALES, "").content("{\"mode\":\"PICKUP\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.delivery.status").value("CANCELLED"));
        assertThat(deliveryEvents(order)).containsExactly("DirectDeliveryRequested", "DirectDeliveryCancelled");
    }

    @Test
    void confirmedPickupOrderCanSwitchToOwnFleetAndIsReadyWhenAlreadyIssued() throws Exception {
        String p = product();
        String order = confirmed(line(p, 10));
        postDraft(issued(order), 10);
        transport();
        mvc.perform(as(put(SO + "/" + order + "/delivery"), company, SALES, "").content(OWN)).andExpect(status().isOk())
                .andExpect(jsonPath("$.delivery.status").value("READY"));
        assertThat(deliveryEvents(order)).containsExactly("DirectDeliveryRequested", "DirectDeliveryReady");
    }

    @Test
    void transportSwitchedOffLaterKeepsTheExistingDelivery() throws Exception {
        String p = product();
        String order = ownDraft(p);
        verb(order, "confirm").andExpect(status().isOk());
        jdbc.update("UPDATE company_entitlements SET modules = '' WHERE company_id = ?", company);
        postDraft(issued(order), 10);
        assertThat(deliveryStatus(order)).isEqualTo("READY");
        get(order, SALES).andExpect(jsonPath("$.delivery.mode").value("OWN_FLEET"));
    }

    @Test
    void deliveryStatusFilter() throws Exception {
        String p = product();
        String a = ownDraft(p);
        verb(a, "confirm").andExpect(status().isOk());
        String b = ownDraft(p);
        verb(b, "confirm").andExpect(status().isOk());
        postDraft(issued(b), 10); // READY
        String c = ownDraft(p);
        verb(c, "confirm").andExpect(status().isOk());
        jdbc.update("UPDATE sales_orders SET delivery_status = 'PLANNED' WHERE id = ?::uuid", c);
        draft(line(p, 1)); // pickup, NONE

        assertThat(ids("?deliveryStatus=READY,PLANNED")).containsExactlyInAnyOrder(b, c);
        assertThat(ids("?deliveryStatus=requested")).containsExactly(a);
        assertThat(ids("")).hasSize(4);
        mvc.perform(as(get(SO + "?deliveryStatus=NOPE"), company, SALES, "")).andExpect(status().isBadRequest());
        mvc.perform(as(get(SO + "?deliveryStatus=READY"), company, SALES, "")).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].deliveryStatus").value("READY"))
                .andExpect(jsonPath("$.content[0].deliveryMode").value("OWN_FLEET"));
    }

    static List<String> keys(JsonNode node) {
        return new ArrayList<>(node.propertyNames());
    }

    List<String> ids(String query) throws Exception {
        String res = mvc.perform(as(get(SO + query), company, SALES, "")).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
        List<String> out = new ArrayList<>();
        json.readTree(res).get("content").forEach(n -> out.add(n.get("id").asString()));
        return out;
    }

    @Test
    void otherCompanyOrderIs404() throws Exception {
        String p = product();
        String order = ownDraft(p);
        verb(order, "confirm").andExpect(status().isOk());
        UUID other = UUID.randomUUID();
        mvc.perform(as(put(SO + "/" + order + "/delivery"), other, SALES, "").content("{\"mode\":\"PICKUP\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(as(post(SO + "/" + order + "/cancel"), other, SALES, "")).andExpect(status().isNotFound());
        mvc.perform(as(get(SO + "/" + order), other, SALES, "")).andExpect(status().isNotFound());
        assertThat(deliveryStatus(order)).isEqualTo("REQUESTED");
        assertThat(deliveryEvents(order)).containsExactly("DirectDeliveryRequested");
    }

    @Test
    void invalidDeliveryShapeIs400() throws Exception {
        String p = product();
        transport();
        for (String bad : List.of("{\"mode\":\"DRONE\"}", "{\"mode\":\"OWN_FLEET\",\"lat\":91}",
                "{\"mode\":\"OWN_FLEET\",\"windowFrom\":\"17:00\",\"windowTo\":\"09:00\"}")) {
            create(withDelivery(bad, line(p, 1))).andExpect(status().isBadRequest());
        }
    }

    @Test
    void existingDirectSaleIssuedUnchanged() throws Exception {
        String p = product();
        String own = ownDraft(p);
        verb(own, "confirm").andExpect(status().isOk());
        String doc = issued(own);
        postDraft(doc, 10);
        String pickup = confirmed(line(p, 10));
        String doc2 = issued(pickup);
        postDraft(doc2, 10);

        JsonNode a = events("DirectSaleIssued", doc).getFirst();
        JsonNode b = events("DirectSaleIssued", doc2).getFirst();
        List<String> expected = List.of("salesOrderId", "salesOrderNumber", "counterpartyId", "companyId", "counterpartyName",
                "warehouseId", "documentId", "documentNumber", "reversal", "postedAt", "lines");
        assertThat(keys(a)).containsExactlyInAnyOrderElementsOf(expected); // jsonb does not keep the key order
        assertThat(keys(b)).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(keys(a.get("lines").get(0)))
                .containsExactlyInAnyOrder("productId", "quantity", "revenueNet", "costNet");
        assertThat(a.get("lines").get(0).get("revenueNet").asString()).isEqualTo("100.00");
        assertThat(a.get("reversal").asBoolean()).isFalse();
    }
}
