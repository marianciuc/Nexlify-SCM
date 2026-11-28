package com.marianciuc.nexifly.inventory.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.common.JsonText;
import com.marianciuc.nexifly.inventory.saga.ReservationService;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.ConfirmReservation;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.ConsumeStock;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.GeoPoint;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.Line;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.PreferredAllocation;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.ReserveStock;

import tools.jackson.databind.JsonNode;

/**
 * Vault note 34 §6/§8/§9 on the real schema: valuation at a date, batch trace FORWARD / BACKWARD (T-WMS-07:
 * PZ → batch → 2 orders → WZ + shipment, MM into a second warehouse), order backward trace, document PDF and the
 * role / tenant rules (T-WMS-08: no cost for WAREHOUSE_OPERATOR / platform moderator, foreign → 404).
 * Every test builds its own seller (two warehouses, one offer) so the shared seed stays untouched.
 */
class StockLedgerIT extends IntegrationTestBase {

    static final UUID MASTER = UUID.fromString("20000000-0000-0000-0000-000000000001");
    static final String FOLIA = "Folia stretch 23 µm, 500 mm, 2,4 kg";
    static final String FOLIA_GTIN = "5901234123457";

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ReservationService reservations;

    UUID seller;
    UUID whA;
    UUID whB;
    UUID offer;
    String codeA;
    String codeB;

    @BeforeEach
    void freshSeller() {
        seller = UUID.randomUUID();
        String suffix = seller.toString().substring(0, 4).toUpperCase();
        codeA = "A" + suffix;
        codeB = "B" + suffix;
        whA = warehouse(codeA, 52.23, 21.01);
        whB = warehouse(codeB, 50.06, 19.94);
        offer = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO offers (id, master_product_id, seller_company_id, sku, status, net_price, unit_cost, tiers)
                VALUES (?, ?, ?, ?, 'ACTIVE', 20.00, 0, '[{"minQty":1,"unitPrice":20.00}]')""",
                offer, MASTER, seller, "SKU-" + offer.toString().substring(0, 8));
    }

    UUID warehouse(String code, double lat, double lng) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO warehouses (id, owner_company_id, code, name, lat, lng) VALUES (?, ?, ?, ?, ?, ?)",
                id, seller, code, "Magazyn " + code, lat, lng);
        return id;
    }

    // ------------------------------------------------------------------ helpers

    MockHttpServletRequestBuilder supervisor(MockHttpServletRequestBuilder b) {
        return as(b, seller, "WAREHOUSE_SUPERVISOR,WAREHOUSE_OPERATOR", "SELL");
    }

    MockHttpServletRequestBuilder operator(MockHttpServletRequestBuilder b) {
        return as(b, seller, "WAREHOUSE_OPERATOR", "SELL");
    }

    MockHttpServletRequestBuilder finance(MockHttpServletRequestBuilder b) {
        return as(b, seller, "COMPANY_FINANCE", "SELL");
    }

    JsonNode call(MockHttpServletRequestBuilder request, ResultMatcher expected) throws Exception {
        String body = mvc.perform(request).andExpect(expected).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        return body.isBlank() ? null : JsonText.mapper().readTree(body);
    }

    static Map<String, Object> line(String batchNo, int qty, String price) {
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("id", "l1");
        l.put("productName", FOLIA);
        l.put("shortName", FOLIA);
        l.put("gtin", FOLIA_GTIN);
        l.put("unit", "szt.");
        l.put("batchNo", batchNo);
        l.put("expiresAt", null);
        l.put("quantity", qty);
        l.put("price", price);
        l.put("weightKgPerUnit", 2.0);
        return l;
    }

    JsonNode postDoc(String type, String warehouse, String target, String batchNo, int qty, String price)
            throws Exception {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("type", type);
        d.put("warehouseCode", warehouse);
        d.put("date", LocalDate.now(NexlifyTime.ZONE).toString());
        d.put("lines", List.of(line(batchNo, qty, price)));
        d.put("costs", List.of());
        if ("PZ".equals(type)) {
            d.put("supplierName", "Stretch-Pol sp. z o.o.");
            d.put("supplierDocNo", "FV IT/7");
        }
        if (target != null) {
            d.put("targetWarehouseCode", target);
        }
        return call(supervisor(post("/api/v1/inventory/documents")).content(JsonText.write(d)), status().isOk());
    }

    UUID batchId(UUID warehouseId, String batchNo) {
        return jdbc.queryForObject("SELECT id FROM batches WHERE warehouse_id = ? AND batch_no = ?", UUID.class,
                warehouseId, batchNo);
    }

    /** Reserves {@code qty} from warehouse A for a new order; returns the order id. */
    UUID order(int qty) {
        UUID orderId = UUID.randomUUID();
        reservations.reserve(new ReserveStock(orderId, "ZAM/IT/" + orderId.toString().substring(0, 6), seller, BALTYK,
                List.of(new Line(offer, null, "SKU", qty)), new GeoPoint(52.2, 21.0), Instant.now().plusSeconds(3600),
                List.of(new PreferredAllocation(whA, offer, qty))));
        return orderId;
    }

    /** PZ 100 × 10.00 in A, MM 30 A → B, order 1 (15) reserved + picked up with a shipment, order 2 (10) reserved. */
    record Scenario(String batchNo, String pzId, String pzNumber, UUID batchA, UUID batchB, UUID order1,
                    UUID order2, UUID shipment, Instant afterPz) {
    }

    Scenario scenario() throws Exception {
        String batchNo = "TR-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        JsonNode pz = postDoc("PZ", codeA, null, batchNo, 100, "10.00");
        Instant afterPz = Instant.now();
        Thread.sleep(5);
        postDoc("MM", codeA, codeB, batchNo, 30, "0");
        UUID order1 = order(15);
        UUID order2 = order(10);
        reservations.confirm(new ConfirmReservation(order1, null));
        UUID shipment = UUID.randomUUID();
        reservations.consume(new ConsumeStock(order1, null, shipment, whA, BALTYK, null));
        return new Scenario(batchNo, pz.get("id").asString(), pz.get("number").asString(), batchId(whA, batchNo),
                batchId(whB, batchNo), order1, order2, shipment, afterPz);
    }

    /** Document / order numbers contain '/', sent URL-encoded as one path segment (%2F). */
    static String seg(String value) {
        return org.springframework.web.util.UriUtils.encodePathSegment(value, StandardCharsets.UTF_8);
    }

    static JsonNode find(JsonNode array, String field, String value) {
        return StreamSupport.stream(array.spliterator(), false)
                .filter(n -> value.equals(n.path(field).asString())).findFirst().orElseThrow();
    }

    // ------------------------------------------------------------------ trace

    @Test
    @DisplayName("T-WMS-07: FORWARD trace — PZ → batch → reservations, WZ with shipment, MM into warehouse B")
    void forwardTrace() throws Exception {
        Scenario s = scenario();
        JsonNode t = call(supervisor(get("/api/v1/inventory/batches/{id}/trace", s.batchA())), status().isOk());
        assertThat(t.get("direction").asString()).isEqualTo("FORWARD");
        assertThat(t.get("maxDepth").asInt()).isEqualTo(5);
        JsonNode b = t.get("batch");
        assertThat(b.get("warehouseCode").asString()).isEqualTo(codeA);
        assertThat(b.get("onHand").asInt()).isEqualTo(55);
        assertThat(b.get("reserved").asInt()).isEqualTo(10);
        assertThat(b.get("unitCost").asString()).isEqualTo("10.00");
        JsonNode receipt = b.get("receipt");
        assertThat(receipt.get("documentType").asString()).isEqualTo("PZ");
        assertThat(receipt.get("documentNo").asString()).isEqualTo(s.pzNumber());
        assertThat(receipt.get("documentId").asString()).isEqualTo(s.pzId());
        assertThat(receipt.get("counterparty").asString()).isEqualTo("Stretch-Pol sp. z o.o.");
        assertThat(receipt.get("quantity").asInt()).isEqualTo(100);

        JsonNode issue = find(b.get("issues"), "orderId", s.order1().toString());
        assertThat(issue.get("quantity").asInt()).isEqualTo(15);
        assertThat(issue.get("wzNumbers").get(0).asString()).startsWith("WZ/");
        assertThat(issue.get("shipmentIds").get(0).asString()).isEqualTo(s.shipment().toString());
        assertThat(issue.get("orderNo").asString()).startsWith("ZAM/IT/");

        JsonNode reservation = find(b.get("reservations"), "orderId", s.order2().toString());
        assertThat(reservation.get("quantity").asInt()).isEqualTo(10);
        assertThat(reservation.get("status").asString()).isEqualTo("ACTIVE");

        JsonNode transfer = b.get("transfers").get(0);
        assertThat(transfer.get("documentNo").asString()).startsWith("MM/");
        assertThat(transfer.get("fromWarehouseCode").asString()).isEqualTo(codeA);
        assertThat(transfer.get("toWarehouseCode").asString()).isEqualTo(codeB);
        assertThat(transfer.get("quantity").asInt()).isEqualTo(30);
        assertThat(transfer.get("batch").get("batchId").asString()).isEqualTo(s.batchB().toString());
        assertThat(transfer.get("batch").get("onHand").asInt()).isEqualTo(30);
        assertThat(b.get("movements").size()).isEqualTo(3); // PZ +100, MM −30, WZ −15
    }

    @Test
    @DisplayName("T-WMS-07: BACKWARD trace — batch in B ← MM ← batch in A ← PZ; batch number works as reference")
    void backwardTrace() throws Exception {
        Scenario s = scenario();
        JsonNode t = call(supervisor(get("/api/v1/inventory/batches/{id}/trace", s.batchB()).param("direction", "backward")),
                status().isOk());
        assertThat(t.get("direction").asString()).isEqualTo("BACKWARD");
        JsonNode b = t.get("batch");
        assertThat(b.get("warehouseCode").asString()).isEqualTo(codeB);
        assertThat(b.has("issues")).isTrue();
        assertThat(b.get("issues").size()).isZero();
        JsonNode source = b.get("transfers").get(0);
        assertThat(source.get("fromWarehouseCode").asString()).isEqualTo(codeA);
        assertThat(source.get("toWarehouseCode").asString()).isEqualTo(codeB);
        assertThat(source.get("batch").get("batchId").asString()).isEqualTo(s.batchA().toString());
        assertThat(source.get("batch").get("receipt").get("documentNo").asString()).isEqualTo(s.pzNumber());

        call(supervisor(get("/api/v1/inventory/batches/{id}/trace", s.batchB()).param("direction", "SIDEWAYS")),
                status().isBadRequest());
        JsonNode byNumber = call(supervisor(get("/api/v1/inventory/batches/{id}/trace", s.batchNo())), status().isOk());
        assertThat(byNumber.get("batch").get("batchNo").asString()).isEqualTo(s.batchNo());
    }

    @Test
    @DisplayName("Order backward trace: batches, PZ, supplier and cost behind an order (by id and by number)")
    void orderTrace() throws Exception {
        Scenario s = scenario();
        JsonNode t = call(supervisor(get("/api/v1/inventory/trace/orders/{id}", s.order1())), status().isOk());
        assertThat(t.get("orderId").asString()).isEqualTo(s.order1().toString());
        JsonNode line = t.get("lines").get(0);
        assertThat(line.get("batchId").asString()).isEqualTo(s.batchA().toString());
        assertThat(line.get("issuedQty").asInt()).isEqualTo(15);
        assertThat(line.get("reservedQty").asInt()).isZero();
        assertThat(line.get("issuedAt").asString()).isNotBlank();
        assertThat(line.get("unitCost").asString()).isEqualTo("10.00");
        assertThat(line.get("supplierName").asString()).isEqualTo("Stretch-Pol sp. z o.o.");
        assertThat(line.get("receipt").get("documentNo").asString()).isEqualTo(s.pzNumber());
        assertThat(line.get("shipmentIds").get(0).asString()).isEqualTo(s.shipment().toString());

        JsonNode reserved = call(supervisor(get("/api/v1/inventory/trace/orders/{id}", s.order2())), status().isOk());
        assertThat(reserved.get("lines").get(0).get("reservedQty").asInt()).isEqualTo(10);
        assertThat(reserved.get("lines").get(0).get("issuedQty").asInt()).isZero();

        String number = t.get("orderNo").asString();
        JsonNode byNumber = call(supervisor(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(java.net.URI.create("/api/v1/inventory/trace/orders/" + seg(number)))), status().isOk());
        assertThat(byNumber.get("orderId").asString()).isEqualTo(s.order1().toString());

        call(supervisor(get("/api/v1/inventory/trace/orders/{id}", UUID.randomUUID())), status().isNotFound());
        call(supervisor(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(java.net.URI.create("/api/v1/inventory/trace/orders/" + seg("ZAM/NOPE/1")))), status().isNotFound());
    }

    @Test
    @DisplayName("T-WMS-08: trace without cost for operator / moderator; foreign tenant 404; buyer 403")
    void traceAccess() throws Exception {
        Scenario s = scenario();
        JsonNode op = call(operator(get("/api/v1/inventory/batches/{id}/trace", s.batchA())), status().isOk());
        assertThat(op.get("batch").has("unitCost")).isFalse();
        assertThat(op.get("batch").get("receipt").has("unitCost")).isFalse();
        assertThat(op.get("batch").get("onHand").asInt()).isEqualTo(55);
        JsonNode opOrder = call(operator(get("/api/v1/inventory/trace/orders/{id}", s.order1())), status().isOk());
        assertThat(opOrder.get("lines").get(0).has("unitCost")).isFalse();

        JsonNode mod = call(as(get("/api/v1/inventory/batches/{id}/trace", s.batchA()), PLATFORM, "PLATFORM_MODERATOR",
                "PLATFORM"), status().isOk());
        assertThat(mod.get("batch").has("unitCost")).isFalse();
        assertThat(mod.get("batch").get("received").asInt()).isEqualTo(100);

        call(warehouse(get("/api/v1/inventory/batches/{id}/trace", s.batchA())), status().isNotFound());
        call(warehouse(get("/api/v1/inventory/trace/orders/{id}", s.order1())), status().isNotFound());
        call(buyer(get("/api/v1/inventory/batches/{id}/trace", s.batchA())), status().isForbidden());
        call(buyer(get("/api/v1/inventory/trace/orders/{id}", s.order1())), status().isForbidden());
    }

    // ------------------------------------------------------------------ recall (BL-50)

    @Test
    @DisplayName("BL-50 recall: batch + MM descendant RECALLED, free stock blocked, affected orders/buyers, BatchRecalled")
    void recallBlocksTheTraceAndNamesTheAffectedOrders() throws Exception {
        Scenario s = scenario();
        JsonNode r = call(supervisor(post("/api/v1/inventory/batches/{id}/recall", s.batchA()))
                .content(JsonText.write(Map.of("reason", "Zanieczyszczenie", "note", "reklamacja dostawcy"))),
                status().isOk());
        assertThat(r.get("status").asString()).isEqualTo("RECALLED");
        assertThat(r.get("reason").asString()).isEqualTo("Zanieczyszczenie — reklamacja dostawcy");
        assertThat(r.get("offerId").asString()).isEqualTo(offer.toString());
        JsonNode a = find(r.get("recalledBatches"), "batchId", s.batchA().toString());
        assertThat(a.get("warehouseCode").asString()).isEqualTo(codeA);
        assertThat(a.get("onHand").asInt()).isEqualTo(55);
        assertThat(a.get("reserved").asInt()).isEqualTo(10);
        assertThat(a.get("blocked").asInt()).as("every unit that is not reserved").isEqualTo(45);
        JsonNode b = find(r.get("recalledBatches"), "batchId", s.batchB().toString());
        assertThat(b.get("warehouseCode").asString()).isEqualTo(codeB);
        assertThat(b.get("blocked").asInt()).isEqualTo(30);
        JsonNode issued = find(r.get("affectedOrders"), "orderId", s.order1().toString());
        assertThat(issued.get("issuedQty").asInt()).isEqualTo(15);
        assertThat(issued.get("reservedQty").asInt()).isZero();
        assertThat(issued.get("buyerCompanyId").asString()).isEqualTo(BALTYK.toString());
        JsonNode reserved = find(r.get("affectedOrders"), "orderId", s.order2().toString());
        assertThat(reserved.get("reservedQty").asInt()).isEqualTo(10);
        assertThat(reserved.get("orderNo").asString()).startsWith("ZAM/IT/");
        assertThat(r.get("affectedBuyerCompanyIds").size()).isEqualTo(1);
        assertThat(r.get("affectedBuyerCompanyIds").get(0).asString()).isEqualTo(BALTYK.toString());

        // Batch card: RECALLED with the reason; the MM descendant too.
        JsonNode card = call(supervisor(get("/api/v1/inventory/batches/{id}", s.batchA())), status().isOk());
        assertThat(card.get("status").asString()).isEqualTo("RECALLED");
        assertThat(card.get("recallReason").asString()).startsWith("Zanieczyszczenie");
        assertThat(card.get("recalledAt").asString()).isNotBlank();
        assertThat(card.get("blocked").asInt()).isEqualTo(45);
        assertThat(jdbc.queryForObject("SELECT status FROM batches WHERE id = ?", String.class, s.batchB()))
                .isEqualTo("RECALLED");

        // One event keyed by the offer; no cost of the seller in it.
        String payload = jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE event_type = 'BatchRecalled' "
                + "AND aggregate_id = ?", String.class, offer);
        JsonNode event = JsonText.mapper().readTree(payload).path("payload");
        assertThat(event.get("stockItemId").asString()).isEqualTo(s.batchA().toString());
        assertThat(event.get("batchNumber").asString()).isEqualTo(s.batchNo());
        assertThat(event.get("affectedOrders").size()).isEqualTo(2);
        assertThat(event.get("affectedBuyerCompanyIds").get(0).asString()).isEqualTo(BALTYK.toString());
        assertThat(event.get("recalledBatchIds").size()).isEqualTo(2);
        assertThat(payload).doesNotContain("unitCost").doesNotContain("10.00");

        // Terminal: a second recall and a (un)block are refused; a released reservation stays blocked, never available.
        JsonNode again = call(supervisor(post("/api/v1/inventory/batches/{id}/recall", s.batchA()))
                .content(JsonText.write(Map.of("reason", "x"))), status().isConflict());
        assertThat(again.get("code").asString()).isEqualTo("BATCH_ALREADY_RECALLED");
        JsonNode unblock = call(supervisor(post("/api/v1/inventory/batches/{id}/block", s.batchA()))
                .content(JsonText.write(Map.of("quantity", 0))), status().isConflict());
        assertThat(unblock.get("code").asString()).isEqualTo("BATCH_ALREADY_RECALLED");
        reservations.release(new com.marianciuc.nexifly.inventory.saga.SagaCommands.ReleaseReservation(s.order2(), null,
                "CANCELLED"));
        Map<String, Object> after = jdbc.queryForMap("SELECT on_hand, reserved, blocked, status FROM batches WHERE id = ?",
                s.batchA());
        assertThat(after).containsEntry("reserved", 0).containsEntry("blocked", 55).containsEntry("status", "RECALLED");

        // A new order finds nothing to reserve in the recalled warehouse stock.
        UUID late = order(5);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reservations WHERE order_id = ? AND status = 'ACTIVE'",
                Integer.class, late)).isZero();
    }

    @Test
    @DisplayName("BL-50 recall: reason required (422), operator 403, foreign 404, consumed batch still recallable")
    void recallRulesAndAccess() throws Exception {
        Scenario s = scenario();
        JsonNode noReason = call(supervisor(post("/api/v1/inventory/batches/{id}/recall", s.batchA()))
                .content(JsonText.write(Map.of("reason", " "))), status().isUnprocessableContent());
        assertThat(noReason.get("code").asString()).isEqualTo("BATCH_RECALL_INVALID");
        call(operator(post("/api/v1/inventory/batches/{id}/recall", s.batchA()))
                .content(JsonText.write(Map.of("reason", "x"))), status().isForbidden());
        call(buyer(post("/api/v1/inventory/batches/{id}/recall", s.batchA()))
                .content(JsonText.write(Map.of("reason", "x"))), status().isForbidden());
        call(warehouse(post("/api/v1/inventory/batches/{id}/recall", s.batchA()))
                .content(JsonText.write(Map.of("reason", "x"))), status().isNotFound());
        call(supervisor(post("/api/v1/inventory/batches/{id}/recall", UUID.randomUUID()))
                .content(JsonText.write(Map.of("reason", "x"))), status().isNotFound());

        // Stock fully issued (nothing on hand): the recall still names the buyers who got it.
        String batchNo = "RC-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Map<String, Object> pzLine = line(batchNo, 15, "10.00");
        pzLine.put("expiresAt", LocalDate.now(NexlifyTime.ZONE).plusDays(60).toString()); // FEFO: before the no-expiry batch
        Map<String, Object> pz = new LinkedHashMap<>();
        pz.put("type", "PZ");
        pz.put("warehouseCode", codeA);
        pz.put("date", LocalDate.now(NexlifyTime.ZONE).toString());
        pz.put("supplierName", "Stretch-Pol sp. z o.o.");
        pz.put("supplierDocNo", "FV IT/8");
        pz.put("lines", List.of(pzLine));
        pz.put("costs", List.of());
        call(supervisor(post("/api/v1/inventory/documents")).content(JsonText.write(pz)), status().isOk());
        UUID only = UUID.randomUUID();
        reservations.reserve(new ReserveStock(only, "ZAM/IT/" + only.toString().substring(0, 6), seller, BALTYK,
                List.of(new Line(offer, null, "SKU", 15)), new GeoPoint(52.2, 21.0), Instant.now().plusSeconds(3600),
                List.of(new PreferredAllocation(whA, offer, 15))));
        reservations.confirm(new ConfirmReservation(only, null));
        reservations.consume(new ConsumeStock(only, null, UUID.randomUUID(), whA, BALTYK, null));
        UUID consumed = batchId(whA, batchNo);
        assertThat(jdbc.queryForObject("SELECT on_hand FROM batches WHERE id = ?", Integer.class, consumed))
                .as("FEFO took the expiring batch for the whole order").isZero();
        JsonNode r = call(as(post("/api/v1/inventory/batches/{id}/recall", consumed), seller, "COMPANY_ADMIN", "SELL")
                .content(JsonText.write(Map.of("reason", "Wada produkcyjna"))), status().isOk());
        assertThat(r.get("status").asString()).isEqualTo("RECALLED");
        assertThat(r.get("affectedOrders").get(0).get("orderId").asString()).isEqualTo(only.toString());
        assertThat(r.get("affectedOrders").get(0).get("issuedQty").asInt()).isEqualTo(15);
    }

    // ------------------------------------------------------------------ valuation

    @Test
    @DisplayName("Valuation now, per warehouse and at a past instant (replayed from the batch cards)")
    void valuation() throws Exception {
        Scenario s = scenario();
        JsonNode now = call(finance(get("/api/v1/inventory/valuation")), status().isOk());
        assertThat(now.get("method").asString()).isEqualTo("BATCH_LAYER");
        assertThat(now.get("source").asString()).isEqualTo("CURRENT");
        assertThat(now.get("currency").asString()).isEqualTo("PLN");
        assertThat(now.get("totalQuantity").asInt()).isEqualTo(85);
        assertThat(now.get("totalValue").asString()).isEqualTo("850.00");
        assertThat(now.get("warehouses").size()).isEqualTo(2);
        JsonNode a = find(now.get("lines"), "warehouseCode", codeA);
        assertThat(a.get("quantity").asInt()).isEqualTo(55);
        assertThat(a.get("value").asString()).isEqualTo("550.00");
        assertThat(a.get("avgUnitCost").asString()).isEqualTo("10.0000");
        assertThat(a.get("layers").get(0).get("batchNo").asString()).isEqualTo(s.batchNo());

        JsonNode onlyB = call(supervisor(get("/api/v1/inventory/valuation").param("warehouseId", codeB)), status().isOk());
        assertThat(onlyB.get("warehouseCode").asString()).isEqualTo(codeB);
        assertThat(onlyB.get("totalQuantity").asInt()).isEqualTo(30);
        JsonNode byId = call(supervisor(get("/api/v1/inventory/valuation").param("warehouseId", whB.toString())
                .param("offerId", offer.toString())), status().isOk());
        assertThat(byId.get("totalValue").asString()).isEqualTo("300.00");

        JsonNode past = call(finance(get("/api/v1/inventory/valuation").param("at", s.afterPz().toString())),
                status().isOk());
        assertThat(past.get("source").asString()).isEqualTo("LEDGER");
        assertThat(past.get("totalQuantity").asInt()).isEqualTo(100);
        assertThat(past.get("totalValue").asString()).isEqualTo("1000.00");

        JsonNode beforeAll = call(finance(get("/api/v1/inventory/valuation")
                .param("at", LocalDate.now(NexlifyTime.ZONE).minusDays(1).toString())), status().isOk());
        assertThat(beforeAll.get("totalQuantity").asInt()).isZero();
        assertThat(beforeAll.get("lines").size()).isZero();

        call(finance(get("/api/v1/inventory/valuation").param("at", "yesterday")), status().isBadRequest());
        call(finance(get("/api/v1/inventory/valuation").param("warehouseId", "NOPE")), status().isNotFound());
        call(operator(get("/api/v1/inventory/valuation")), status().isForbidden());
        call(buyer(get("/api/v1/inventory/valuation")), status().isForbidden());
    }

    // ------------------------------------------------------------------ PDF

    @Test
    @DisplayName("Document PDF: PZ by id and by number, saga WZ from the batch card; foreign / unknown 404")
    void documentPdf() throws Exception {
        Scenario s = scenario();
        byte[] pz = mvc.perform(supervisor(get("/api/v1/inventory/documents/{id}/pdf", s.pzId()))
                        .accept(MediaType.APPLICATION_PDF, MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", MediaType.APPLICATION_PDF_VALUE))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString(".pdf")))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(pz, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");

        mvc.perform(operator(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(java.net.URI.create("/api/v1/inventory/documents/" + seg(s.pzNumber()) + "/pdf")))
                        .accept(MediaType.APPLICATION_PDF, MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(status().isOk());

        String wz = jdbc.queryForObject("SELECT document_no FROM batch_movements WHERE order_id = ? AND document_type = 'WZ' LIMIT 1",
                String.class, s.order1());
        byte[] wzPdf = mvc.perform(as(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(java.net.URI.create("/api/v1/inventory/documents/" + seg(wz) + "/pdf")), seller, "COMPANY_FINANCE", "SELL")
                        .accept(MediaType.APPLICATION_PDF, MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(wzPdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");

        mvc.perform(warehouse(get("/api/v1/inventory/documents/{id}/pdf", s.pzId()))
                        .accept(MediaType.APPLICATION_PDF, MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(status().isNotFound());
        mvc.perform(warehouse(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(java.net.URI.create("/api/v1/inventory/documents/" + seg(wz) + "/pdf")))
                        .accept(MediaType.APPLICATION_PDF, MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(status().isNotFound());
        mvc.perform(buyer(get("/api/v1/inventory/documents/{id}/pdf", s.pzId()))
                        .accept(MediaType.APPLICATION_PDF, MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(status().isForbidden());
    }
}
