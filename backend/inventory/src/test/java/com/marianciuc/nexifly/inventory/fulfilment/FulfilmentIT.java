package com.marianciuc.nexifly.inventory.fulfilment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class FulfilmentIT extends IntegrationTestBase {

    static final String SZC1 = "10000000-0000-0000-0000-000000000001";
    static final String CHEMPOL = "30000000-0000-0000-0000-000000000008";
    /** CP5-2604-B, expires 2026-12-20: FEFO-first ChemPol batch in SZC1. */
    static final String CHEMPOL_FEFO = "40000000-0000-0000-0000-000000000013";
    /** CP5-2610-A, expires 2027-10-01. */
    static final String CHEMPOL_LATER = "40000000-0000-0000-0000-000000000012";
    /** Orders-lane seed order ZAM/2026/11/0004 (IN_PROCESSING at Mega-Trade GDY1), aligned in V906. */
    static final String SEED_0004 = "00000000-0000-0000-00a0-000000000004";

    @Autowired
    JdbcTemplate jdbc;

    /** A paid order of Hurtownia Bałtyk: CONFIRMED reservation (+ order-events metadata) on the given batch. */
    private String paidOrder(String batchId, int qty) {
        UUID order = UUID.randomUUID();
        UUID reservation = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO reservations (id, order_id, seller_company_id, status, created_at, updated_at)
                VALUES (?, ?, ?, 'CONFIRMED', now(), now())
                """, reservation, order, AGRO);
        jdbc.update("""
                INSERT INTO reservation_lines (id, reservation_id, offer_id, batch_id, warehouse_id, qty, consumed_qty)
                VALUES (?, ?, ?::uuid, ?::uuid, ?::uuid, ?, 0)
                """, UUID.randomUUID(), reservation, CHEMPOL, batchId, SZC1, qty);
        jdbc.update("UPDATE batches SET reserved = reserved + ? WHERE id = ?::uuid", qty, batchId);
        jdbc.update("""
                INSERT INTO fulfilment_order_refs (order_id, order_number, buyer_company_id, buyer_name, delivery_start,
                    delivery_end, delivery_city, updated_at)
                VALUES (?, ?, ?, 'Hurtownia Bałtyk sp. z o.o.', now() + interval '1 day', now() + interval '1 day 4 hours',
                    'Gdańsk', now())
                """, order, "ZAM/T/" + order.toString().substring(0, 8), BALTYK);
        return order.toString();
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder megaWarehouse(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b) {
        return as(b, MEGA, "WAREHOUSE_SUPERVISOR,WAREHOUSE_OPERATOR", "BUY,SELL");
    }

    private String lineId(String orderId) throws Exception {
        String json = mvc.perform(warehouse(get("/api/v1/fulfillment/orders"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> ids = JsonPath.read(json, "$[?(@.id == '%s')].lines[0].id".formatted(orderId));
        return ids.getFirst();
    }

    private long outbox(String eventType, String aggregateId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE event_type = ? AND aggregate_id = ?::uuid",
                Long.class, eventType, aggregateId);
    }

    private int reserved(String batchId) {
        return jdbc.queryForObject("SELECT reserved FROM batches WHERE id = ?::uuid", Integer.class, batchId);
    }

    @Test
    void queueMatchesTheFulfillmentOrderShape() throws Exception {
        String o = "$[?(@.id == '" + SEED_0004 + "')]";
        mvc.perform(megaWarehouse(get("/api/v1/fulfillment/orders")))
                .andExpect(status().isOk())
                .andExpect(jsonPath(o + ".orderNumber").value(contains("ZAM/2026/11/0004")))
                .andExpect(jsonPath(o + ".buyerName").value(contains("Hurtownia Bałtyk sp. z o.o.")))
                .andExpect(jsonPath(o + ".warehouseCode").value(contains("GDY1")))
                .andExpect(jsonPath(o + ".status").value(contains("IN_PROCESSING")))
                .andExpect(jsonPath(o + ".deliveryCity").value(contains("Gdańsk")))
                .andExpect(jsonPath(o + ".wzNumber").value(contains("WZ/GDY1/2026/11/0004")))
                .andExpect(jsonPath(o + ".wzStatus").value(contains("DRAFT")))
                .andExpect(jsonPath(o + ".lines[0].productName").value(contains("Folia stretch 23 µm 1,5 kg")))
                .andExpect(jsonPath(o + ".lines[0].batchNo").value(contains("P/2026/10/021")))
                .andExpect(jsonPath(o + ".lines[0].quantity").value(contains(24)))
                .andExpect(jsonPath(o + ".lines[0].fefo").value(contains(true)))
                .andExpect(jsonPath(o + ".lines[1].status").value(contains("PENDING")));
        String json = mvc.perform(megaWarehouse(get("/api/v1/fulfillment/orders"))).andReturn().getResponse()
                .getContentAsString();
        List<Object> start = JsonPath.read(json, o + ".deliveryStart");
        List<Object> cutoff = JsonPath.read(json, o + ".cutoffAt");
        List<Object> weight = JsonPath.read(json, o + ".weightKg");
        assertThat(start.getFirst()).isInstanceOf(String.class);
        assertThat(cutoff.getFirst()).isInstanceOf(String.class);
        assertThat(weight.getFirst()).isInstanceOf(Number.class);
    }

    @Test
    void confirmedReservationEntersTheQueueAndFirstPickStartsProcessing() throws Exception {
        String order = paidOrder(CHEMPOL_FEFO, 2);
        mvc.perform(warehouse(get("/api/v1/fulfillment/orders")))
                .andExpect(jsonPath("$[?(@.id == '%s')].status".formatted(order)).value(contains("PAID")));
        String line = lineId(order);
        mvc.perform(warehouse(post("/api/v1/fulfillment/orders/{id}/picks", order))
                        .content("{\"orderId\":\"%s\",\"lineId\":\"%s\",\"quantity\":1}".formatted(order, line)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROCESSING"))
                .andExpect(jsonPath("$.lines[0].picked").value(1))
                .andExpect(jsonPath("$.lines[0].status").value("PARTIAL"));
        mvc.perform(warehouse(post("/api/v1/fulfillment/orders/{id}/picks", order))
                        .content("{\"orderId\":\"%s\",\"lineId\":\"%s\",\"quantity\":2}".formatted(order, line)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].status").value("PICKED"));
        assertThat(outbox("FulfilmentStarted", order)).isEqualTo(1);
        mvc.perform(warehouse(post("/api/v1/fulfillment/orders/{id}/picks", order))
                        .content("{\"orderId\":\"%s\",\"lineId\":\"%s\",\"quantity\":3}".formatted(order, line)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PICK_INVALID_QUANTITY"));
    }

    @Test
    void packAndReadyPublishShipmentReady() throws Exception {
        String order = paidOrder(CHEMPOL_FEFO, 2);
        String line = lineId(order);
        mvc.perform(warehouse(post("/api/v1/fulfillment/orders/{id}/ready", order)).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_INVALID_TRANSITION"))
                .andExpect(jsonPath("$.errors[0].field").value("status"));
        mvc.perform(warehouse(post("/api/v1/fulfillment/orders/{id}/handling-units", order)).content("{}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("NOTHING_TO_PACK"));
        mvc.perform(warehouse(post("/api/v1/fulfillment/orders/{id}/picks", order))
                        .content("{\"lineId\":\"%s\",\"quantity\":2}".formatted(line)))
                .andExpect(status().isOk());
        String json = mvc.perform(warehouse(post("/api/v1/fulfillment/orders/{id}/handling-units", order))
                        .content("{\"orderId\":\"%s\"}".formatted(order)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.units[0].type").value("EUR_PALLET"))
                .andExpect(jsonPath("$.units[0].contents").value("Środek czyszczący × 2"))
                .andReturn().getResponse().getContentAsString();
        String sscc = JsonPath.read(json, "$.units[0].sscc");
        assertThat(sscc).startsWith("(00)");
        assertThat(Sscc.isValid(sscc)).isTrue();
        Number weight = JsonPath.read(json, "$.units[0].weightKg");
        assertThat(weight.doubleValue()).isEqualTo(25 + 2 * 5.4, org.assertj.core.data.Offset.offset(0.6));

        mvc.perform(warehouse(post("/api/v1/fulfillment/orders/{id}/ready", order)).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY_FOR_PLANNING"));
        assertThat(outbox("ShipmentReady", order)).isEqualTo(1);
        mvc.perform(warehouse(post("/api/v1/fulfillment/orders/{id}/picks", order))
                        .content("{\"lineId\":\"%s\",\"quantity\":1}".formatted(line)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_INVALID_TRANSITION"));
    }

    @Test
    void batchChangeMovesTheReservationAndMarksTheFefoDeviation() throws Exception {
        String order = paidOrder(CHEMPOL_FEFO, 2);
        String line = lineId(order);
        int fefoBefore = reserved(CHEMPOL_FEFO);
        int laterBefore = reserved(CHEMPOL_LATER);
        mvc.perform(warehouse(post("/api/v1/fulfillment/orders/{id}/batch-change", order))
                        .content("{\"lineId\":\"%s\",\"batchNo\":\"CP5-2610-A\",\"reason\":\"Uszkodzone opakowania\"}".formatted(line)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].batchNo").value("CP5-2610-A"))
                .andExpect(jsonPath("$.lines[0].batchExpiresAt").value("2027-10-01"))
                .andExpect(jsonPath("$.lines[0].fefo").value(false))
                .andExpect(jsonPath("$.lines[0].deviationReason").value("Uszkodzone opakowania"));
        assertThat(reserved(CHEMPOL_FEFO)).isEqualTo(fefoBefore - 2);
        assertThat(reserved(CHEMPOL_LATER)).isEqualTo(laterBefore + 2);
        assertThat(jdbc.queryForObject("""
                SELECT rl.batch_id::text FROM reservation_lines rl JOIN reservations r ON r.id = rl.reservation_id
                WHERE r.order_id = ?::uuid
                """, String.class, order)).isEqualTo(CHEMPOL_LATER);
        mvc.perform(warehouse(post("/api/v1/fulfillment/orders/{id}/batch-change", order))
                        .content("{\"lineId\":\"%s\",\"batchNo\":\"NOPE\",\"reason\":\"x\"}".formatted(line)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BATCH_ALREADY_CONSUMED"));
        mvc.perform(warehouse(post("/api/v1/fulfillment/orders/{id}/batch-change", order))
                        .content("{\"lineId\":\"%s\",\"batchNo\":\" \",\"reason\":\"x\"}".formatted(line)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void releasedReservationLeavesTheQueueAndForeignTenantsSee404() throws Exception {
        String order = paidOrder(CHEMPOL_FEFO, 1);
        mvc.perform(warehouse(get("/api/v1/fulfillment/orders")))
                .andExpect(jsonPath("$[*].id").value(hasItem(order)));
        mvc.perform(as(post("/api/v1/fulfillment/orders/{id}/ready", order), MEGA, "WAREHOUSE_OPERATOR", "BUY,SELL")
                        .content("{}"))
                .andExpect(status().isNotFound());
        jdbc.update("UPDATE reservations SET status = 'RELEASED' WHERE order_id = ?::uuid", order);
        jdbc.update("UPDATE batches SET reserved = reserved - 1 WHERE id = ?::uuid", CHEMPOL_FEFO);
        mvc.perform(warehouse(get("/api/v1/fulfillment/orders")))
                .andExpect(jsonPath("$[*].id").value(org.hamcrest.Matchers.not(hasItem(order))));
        mvc.perform(buyer(get("/api/v1/fulfillment/orders"))).andExpect(status().isForbidden());
    }
}
