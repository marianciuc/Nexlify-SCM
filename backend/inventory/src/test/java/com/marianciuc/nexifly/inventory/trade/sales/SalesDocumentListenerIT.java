package com.marianciuc.nexifly.inventory.trade.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.inventory.trade.TradeEventSchema;

import tools.jackson.databind.JsonNode;

@Tag("integration")
class SalesDocumentListenerIT extends SalesIssueItBase {

    BigDecimal factSum(String orderLine) {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(amount_net), 0) FROM trade_line_facts WHERE order_line_id = ?::uuid
                AND reversed_at IS NULL""", BigDecimal.class, orderLine);
    }

    @Test
    void twoLinesSameProductDifferentPricesKeepTheirOwnIssuedAndRevenue() throws Exception {
        String p = product("LS-1", null);
        batch(p, 4, "B1", 10, "1.00");
        batch(p, 6, "B2", 40, "1.00");
        String order = confirmed(line(p, null, 5, "10.00", "null"), line(p, null, 5, "12.00", "null"));
        List<String> ol = orderLines(order);
        String doc = issued(order);
        assertThat(docLines(doc)).extracting(l -> l.get("order_line_id") + "/" + l.get("batch_no") + "/" + l.get("quantity"))
                .containsExactly(ol.get(0) + "/B1/4", ol.get(0) + "/B2/1", ol.get(1) + "/B2/5");

        postDraft(doc, 4, 1, 2); // 7 pieces: A gets 5, B gets 2

        assertThat(issuedBase(ol.get(0))).isEqualTo(5);
        assertThat(issuedBase(ol.get(1))).isEqualTo(2);
        assertThat(factSum(ol.get(0))).isEqualByComparingTo("50.00");
        assertThat(factSum(ol.get(1))).isEqualByComparingTo("24.00");
        List<Map<String, Object>> facts = jdbc.queryForList("""
                SELECT f.order_line_id::text AS ol, f.kind, f.base_quantity, f.counterparty_id::text AS cp, f.order_id::text AS o
                FROM trade_line_facts f JOIN stock_document_lines l ON l.id = f.document_line_id
                WHERE l.document_id = ?::uuid ORDER BY l.line_no""", doc);
        assertThat(facts).extracting(f -> f.get("ol")).containsExactly(ol.get(0), ol.get(0), ol.get(1));
        assertThat(facts).allSatisfy(f -> assertThat(f).containsEntry("kind", "SALE").containsEntry("cp", cp)
                .containsEntry("o", order));
        assertThat(orderStatus(order)).isEqualTo("PARTIALLY_ISSUED");
    }

    @Test
    void cartonLineIssuedIsCountedInBaseQuantity() throws Exception {
        String p = product("LS-2", null);
        carton(p, 12);
        batch(p, 36, "B1", null, "1.00");
        String order = confirmed(line(p, "karton", 3, "100.00", "null"));
        String ol = orderLines(order).getFirst();
        assertThat(jdbc.queryForObject("SELECT base_quantity FROM sales_order_lines WHERE id = ?::uuid", Integer.class,
                ol)).isEqualTo(36);
        String doc = issued(order);
        assertThat(docLines(doc).getFirst()).containsEntry("quantity", 36);

        postDraft(doc, 24);

        assertThat(issuedBase(ol)).isEqualTo(24);
        assertThat(orderStatus(order)).isEqualTo("PARTIALLY_ISSUED");
        // 24 of 36 base pieces: two thirds of 300.00
        assertThat(factSum(ol)).isEqualByComparingTo("200.00");
    }

    @Test
    void fullIssueMovesToIssued() throws Exception {
        String p = product("LS-3", null);
        batch(p, 10, "B1", null, "1.00");
        String order = confirmed(line(p, null, 10, "5.00", "null"));
        postDraft(issued(order), 10);
        assertThat(orderStatus(order)).isEqualTo("ISSUED");
        assertThat(issuedBase(orderLines(order).getFirst())).isEqualTo(10);
    }

    @Test
    void stornoOfClosedOrderKeepsClosedAndIssuedGoesDown() throws Exception {
        String p = product("LS-4", null);
        batch(p, 20, "B1", null, "1.00");
        String order = confirmed(line(p, null, 10, "5.00", "null"));
        String ol = orderLines(order).getFirst();
        String doc = issued(order);
        postDraft(doc, 4);
        verb(order, "close").andExpect(status().isOk());
        assertThat(orderStatus(order)).isEqualTo("CLOSED");

        storno(doc, SUPERVISOR).andExpect(status().isNoContent());

        assertThat(issuedBase(ol)).isZero();
        assertThat(orderStatus(order)).isEqualTo("CLOSED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM trade_line_facts WHERE order_line_id = ?::uuid AND reversed_at IS NOT NULL",
                Integer.class, ol)).isEqualTo(1);
        assertThat(factSum(ol)).isEqualByComparingTo("0");

        // a fully issued order: first storno -> PARTIALLY_ISSUED, second -> CONFIRMED
        String second = confirmed(line(p, null, 10, "5.00", "null"));
        String a = issued(second);
        postDraft(a, 6);
        String b = issued(second);
        postDraft(b, 4);
        assertThat(orderStatus(second)).isEqualTo("ISSUED");
        storno(b, SUPERVISOR).andExpect(status().isNoContent());
        assertThat(orderStatus(second)).isEqualTo("PARTIALLY_ISSUED");
        assertThat(issuedBase(orderLines(second).getFirst())).isEqualTo(6);
        storno(a, SUPERVISOR).andExpect(status().isNoContent());
        assertThat(orderStatus(second)).isEqualTo("CONFIRMED");
        assertThat(issuedBase(orderLines(second).getFirst())).isZero();
    }

    @Test
    void stornoNeedsASupervisor() throws Exception {
        String p = product("LS-4B", null);
        batch(p, 5, "B1", null, "1.00");
        String order = confirmed(line(p, null, 5, "5.00", "null"));
        String doc = issued(order);
        postDraft(doc, 5);
        storno(doc, OPERATOR).andExpect(status().isForbidden());
        assertThat(orderStatus(order)).isEqualTo("ISSUED");
    }

    @Test
    void reversalEventHasNegatedLinesAndNoOrderId() throws Exception {
        String p = product("LS-5", null);
        batch(p, 10, "B1", null, "2.50");
        String order = confirmed(line(p, null, 10, "7.00", "null"));
        String doc = issued(order);
        postDraft(doc, 4);
        storno(doc, SUPERVISOR).andExpect(status().isNoContent());

        List<JsonNode> events = events("DirectSaleIssued", doc);
        assertThat(events).hasSize(2);
        JsonNode posted = events.get(0);
        JsonNode reversed = events.get(1);
        assertThat(posted.get("reversal").asBoolean()).isFalse();
        assertThat(posted.get("salesOrderId").asString()).isEqualTo(order);
        assertThat(posted.get("counterpartyId").asString()).isEqualTo(cp);
        assertThat(posted.get("companyId").asString()).isEqualTo(company.toString());
        assertThat(posted.get("warehouseId").asString()).isEqualTo(wh);
        assertThat(posted.get("documentId").asString()).isEqualTo(doc);
        assertThat(posted.get("documentNumber").asString()).startsWith("WZ/");
        assertThat(posted.get("salesOrderNumber").asString()).startsWith("ZS/");
        assertThat(posted.get("postedAt").asString()).isNotBlank();
        JsonNode line = posted.get("lines").get(0);
        assertThat(line.get("productId").asString()).isEqualTo(p);
        assertThat(line.get("quantity").asInt()).isEqualTo(4);
        assertThat(new BigDecimal(line.get("revenueNet").asString())).isEqualByComparingTo("28.00");
        assertThat(new BigDecimal(line.get("costNet").asString())).isEqualByComparingTo("10.00");

        assertThat(reversed.get("reversal").asBoolean()).isTrue();
        String cancelledAt = jdbc.queryForObject("SELECT to_char(cancelled_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS') FROM stock_documents WHERE id = ?::uuid",
                String.class, doc);
        assertThat(reversed.get("postedAt").asString()).startsWith(cancelledAt);
        assertThat(reversed.get("postedAt").asString()).isNotEqualTo(posted.get("postedAt").asString());
        JsonNode back = reversed.get("lines").get(0);
        assertThat(back.get("quantity").asInt()).isEqualTo(-4);
        assertThat(new BigDecimal(back.get("revenueNet").asString())).isEqualByComparingTo("-28.00");
        assertThat(new BigDecimal(back.get("costNet").asString())).isEqualByComparingTo("-10.00");
        for (JsonNode e : events) {
            assertThat(e.has("orderId")).isFalse();
            assertThat(e.has("sellerCompanyId")).isFalse();
        }
    }

    @Test
    void directSaleIssuedPayloadsMatchTheSchema() throws Exception {
        TradeEventSchema schema = TradeEventSchema.load();
        String p = product("LS-C1", null);
        batch(p, 10, "B1", null, "2.50");
        String order = confirmed(line(p, null, 10, "7.00", "null"));
        String doc = issued(order);
        postDraft(doc, 4);
        storno(doc, SUPERVISOR).andExpect(status().isNoContent());

        List<JsonNode> events = events("DirectSaleIssued", doc);
        assertThat(events).hasSize(2);
        for (JsonNode e : events) {
            assertThat(schema.validate("DirectSaleIssued", e)).isEmpty();
            assertThat(e.has("orderId")).isFalse();
            assertThat(e.has("sellerCompanyId")).isFalse();
        }
        assertThat(events.get(0).get("reversal").asBoolean()).isFalse();
        assertThat(events.get(1).get("reversal").asBoolean()).isTrue();
    }

    @Test
    void saleEventCarriesCounterpartyName() throws Exception {
        String p = product("LS-CN", null);
        batch(p, 10, "B1", null, "2.50");
        String order = confirmed(line(p, null, 10, "7.00", "null"));
        String name = jdbc.queryForObject("SELECT cp_name FROM sales_orders WHERE id = ?::uuid", String.class, order);
        assertThat(name).isNotBlank();
        String doc = issued(order);
        postDraft(doc, 4);
        storno(doc, SUPERVISOR).andExpect(status().isNoContent());

        List<JsonNode> events = events("DirectSaleIssued", doc);
        assertThat(events).hasSize(2);
        for (JsonNode e : events) {
            assertThat(e.get("counterpartyName").asString()).isEqualTo(name);
        }
    }

    @Test
    void postedEventLinesSumToLineNetAcrossThreeWz() throws Exception {
        String p = product("LS-6", null);
        batch(p, 3, "B1", null, "1.00");
        String order = confirmed(line(p, null, 3, "3.3367", "null"));
        String ol = orderLines(order).getFirst();
        BigDecimal lineNet = jdbc.queryForObject("SELECT line_net FROM sales_order_lines WHERE id = ?::uuid",
                BigDecimal.class, ol);
        assertThat(lineNet).isEqualByComparingTo("10.01");
        BigDecimal sum = BigDecimal.ZERO;
        List<String> amounts = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            String doc = issued(order);
            postDraft(doc, 1);
            for (JsonNode e : events("DirectSaleIssued", doc)) {
                for (JsonNode l : e.get("lines")) {
                    BigDecimal a = new BigDecimal(l.get("revenueNet").asString());
                    amounts.add(a.toPlainString());
                    sum = sum.add(a);
                }
            }
        }
        assertThat(amounts).containsExactly("3.34", "3.33", "3.34");
        assertThat(sum).isEqualByComparingTo(lineNet);
        assertThat(factSum(ol)).isEqualByComparingTo(lineNet);
    }

    @Test
    void postingMoreThanOrderedIs422AndNothingMoves() throws Exception {
        String p = product("LS-7", null);
        batch(p, 10, "B1", null, "1.00");
        String order = confirmed(line(p, null, 4, "5.00", "null"));
        String ol = orderLines(order).getFirst();
        String doc = issued(order);
        assertThat(docLines(doc).getFirst()).containsEntry("quantity", 4);
        // a draft save does not compare quantities; the post does
        String body = wzBody(doc, List.of(Map.of("id", "l1", "productId", p, "batchNo", "B1", "quantity", 6, "price", "0")));
        saveWz(body, SUPERVISOR).andExpect(status().isOk());
        postWz(body, SUPERVISOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SALES_ORDER_OVER_ISSUE"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("LS-7")));
        assertThat(onHandOf("B1")).isEqualTo(10);
        assertThat(docStatus(doc)).isEqualTo("DRAFT");
        assertThat(issuedBase(ol)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM trade_line_facts WHERE company_id = ?", Integer.class,
                company)).isZero();
        assertThat(events("DirectSaleIssued", doc)).isEmpty();
    }

    @Test
    void postingAWzOfAClosedOrderIs409AndRollsEverythingBack() throws Exception {
        String p = product("LS-16", null);
        batch(p, 10, "B1", null, "1.00");
        String order = confirmed(line(p, null, 10, "5.00", "null"));
        String ol = orderLines(order).getFirst();
        String first = issued(order);
        postDraft(first, 4);
        String second = issued(order);
        // close is refused while the draft exists, so the state is forced
        jdbc.update("UPDATE sales_orders SET status = 'CLOSED' WHERE id = ?::uuid", order);
        int onHand = onHandOf("B1");

        postWz(wzBody(second, 6), SUPERVISOR).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SALES_ORDER_INVALID_TRANSITION"));

        assertThat(onHandOf("B1")).isEqualTo(onHand);
        assertThat(docStatus(second)).isEqualTo("DRAFT");
        assertThat(issuedBase(ol)).isEqualTo(4);
        assertThat(orderStatus(order)).isEqualTo("CLOSED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM trade_line_facts WHERE order_line_id = ?::uuid",
                Integer.class, ol)).isEqualTo(1);
        assertThat(events("DirectSaleIssued", second)).isEmpty();
    }

    @Test
    void closeWithOpenWzDraftIs409() throws Exception {
        String p = product("LS-17", null);
        batch(p, 10, "B1", null, "1.00");
        String order = confirmed(line(p, null, 10, "5.00", "null"));
        postDraft(issued(order), 4);
        issued(order);
        verb(order, "close").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SALES_ORDER_OPEN_DOCUMENT"));
        assertThat(orderStatus(order)).isEqualTo("PARTIALLY_ISSUED");
    }

    @Test
    void reissueAfterMiddleStornoClosesTheCentGap() throws Exception {
        String p = product("LS-18", null);
        batch(p, 3, "B1", null, "1.00");
        String order = confirmed(line(p, null, 3, "3.3333", "null"));
        String ol = orderLines(order).getFirst();
        assertThat(jdbc.queryForObject("SELECT line_net FROM sales_order_lines WHERE id = ?::uuid", BigDecimal.class,
                ol)).isEqualByComparingTo("10.00");
        List<String> docs = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            String d = issued(order);
            postDraft(d, 1);
            docs.add(d);
        }
        assertThat(factSum(ol)).isEqualByComparingTo("10.00");
        storno(docs.get(1), SUPERVISOR).andExpect(status().isNoContent());
        String again = issued(order);
        postDraft(again, 1);
        assertThat(factSum(ol)).isEqualByComparingTo("10.00");
        assertThat(orderStatus(order)).isEqualTo("ISSUED");
    }

    @Test
    void batchExpiringTodayIsNotAvailableAndNotIssued() throws Exception {
        String p = product("LS-19", null);
        batch(p, 5, "TODAY", 0, "1.00");
        String order = confirmed(line(p, null, 5, "5.00", "null"));
        get(order, SALES).andExpect(jsonPath("$.lines[0].availableNow").value(0));
        issue(order, company, SUPERVISOR).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SALES_ORDER_NOTHING_TO_ISSUE"));
    }

    @Test
    void costIsBatchUnitCostSnapshotNotLaterPzk() throws Exception {
        String p = product("LS-8", null);
        String pz = """
                {"type":"PZ","warehouseCode":"%s","date":"%s","supplierName":"Dostawca","supplierDocNo":"FV 1",
                 "lines":[{"id":"l1","productId":"%s","batchNo":"BZK","quantity":100,"price":"10.00","weightKgPerUnit":1.0}],
                 "costs":[{"id":"c1","kind":"TRANSPORT","amount":"50.00","key":"weight"}]}
                """.formatted(whCode(), java.time.LocalDate.now(com.marianciuc.nexifly.commons.time.NexlifyTime.ZONE), p);
        JsonNode pzDoc = tree(postWz(pz, SUPERVISOR).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
        String order = confirmed(line(p, null, 10, "20.00", "null"));
        String doc = issued(order);
        postDraft(doc, 10);
        String ol = orderLines(order).getFirst();
        BigDecimal cost = jdbc.queryForObject("SELECT cost_net FROM trade_line_facts WHERE order_line_id = ?::uuid",
                BigDecimal.class, ol);
        assertThat(cost).isEqualByComparingTo("105.00"); // 10.50 per unit

        Map<String, Object> pzk = new LinkedHashMap<>();
        pzk.put("type", "PZK");
        pzk.put("warehouseCode", whCode());
        pzk.put("date", java.time.LocalDate.now(com.marianciuc.nexifly.commons.time.NexlifyTime.ZONE).toString());
        pzk.put("refDocNo", pzDoc.get("number").asString());
        pzk.put("correction", Map.of("costKind", "TRANSPORT", "amount", "+40.00", "key", "weight"));
        pzk.put("lines", List.of());
        pzk.put("costs", List.of());
        JsonNode pzkDraft = tree(saveWz(json.writeValueAsString(pzk), SUPERVISOR).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        pzk.put("id", pzkDraft.get("id").asString());
        postWz(json.writeValueAsString(pzk), SUPERVISOR).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT unit_cost FROM batches WHERE batch_no = 'BZK' AND seller_company_id = ?",
                BigDecimal.class, company)).isEqualByComparingTo("10.90");

        assertThat(jdbc.queryForObject("SELECT cost_net FROM trade_line_facts WHERE order_line_id = ?::uuid",
                BigDecimal.class, ol)).isEqualByComparingTo("105.00");
    }

    @Test
    void wzWithForeignProductIs422OnDraftAndOnPost() throws Exception {
        String p = product("LS-9", null);
        String other = product("LS-9B", null);
        batch(p, 5, "B1", null, "1.00");
        batch(other, 5, "B9", null, "1.00");
        String order = confirmed(line(p, null, 5, "5.00", "null"));
        String doc = issued(order);
        String body = wzBody(doc, List.of(Map.of("id", "l1", "productId", other, "batchNo", "B9", "quantity", 1,
                "price", "0")));
        saveWz(body, SUPERVISOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRADE_DOCUMENT_PRODUCT_NOT_IN_ORDER"));
        postWz(body, SUPERVISOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRADE_DOCUMENT_PRODUCT_NOT_IN_ORDER"));
        assertThat(docStatus(doc)).isEqualTo("DRAFT");
        assertThat(onHandOf("B9")).isEqualTo(5);
    }

    @Test
    void wzLineWithOtherOrdersLineIdIs422() throws Exception {
        String p = product("LS-10", null);
        batch(p, 10, "B1", null, "1.00");
        String order = confirmed(line(p, null, 5, "5.00", "null"));
        String otherOrder = confirmed(line(p, null, 5, "5.00", "null"));
        String doc = issued(order);
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("id", "l1");
        l.put("productId", p);
        l.put("batchNo", "B1");
        l.put("quantity", 1);
        l.put("price", "0");
        l.put("orderLineId", orderLines(otherOrder).getFirst());
        saveWz(wzBody(doc, List.of(l)), SUPERVISOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRADE_DOCUMENT_LINE_MISMATCH"));
        postWz(wzBody(doc, List.of(l)), SUPERVISOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRADE_DOCUMENT_LINE_MISMATCH"));
        // a random id is no line of any order
        l.put("orderLineId", UUID.randomUUID().toString());
        saveWz(wzBody(doc, List.of(l)), SUPERVISOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRADE_DOCUMENT_LINE_MISMATCH"));
    }

    @Test
    void lineWithoutOrderLineIdTakesTheOnlyLineOfItsProductAndIsAmbiguousOtherwise() throws Exception {
        String p = product("LS-11", null);
        batch(p, 20, "B1", null, "1.00");
        String single = confirmed(line(p, null, 5, "5.00", "null"));
        String doc = issued(single);
        // a new line (no key to match a stored one) with no orderLineId
        String body = wzBody(doc, List.of(Map.of("id", "x9", "productId", p, "batchNo", "B1", "quantity", 2, "price", "0")));
        saveWz(body, SUPERVISOR).andExpect(status().isOk());
        assertThat(docLines(doc).getFirst()).containsEntry("order_line_id", orderLines(single).getFirst());

        String twice = confirmed(line(p, null, 5, "5.00", "null"), line(p, null, 5, "6.00", "null"));
        String doc2 = issued(twice);
        saveWz(wzBody(doc2, List.of(Map.of("id", "x9", "productId", p, "batchNo", "B1", "quantity", 2, "price", "0"))),
                SUPERVISOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRADE_DOCUMENT_LINE_MISMATCH"));
    }

    @Test
    void orderDraftCannotMoveToAnotherWarehouse() throws Exception {
        String p = product("LS-13", null);
        batch(p, 5, "B1", null, "1.00");
        String order = confirmed(line(p, null, 5, "5.00", "null"));
        String doc = issued(order);
        String other = jdbc.queryForObject("SELECT code FROM warehouses WHERE id = ?::uuid", String.class,
                warehouse());
        Map<String, Object> body = json.readValue(wzBody(doc, 2), new tools.jackson.core.type.TypeReference<>() {
        });
        body.put("warehouseCode", other);
        saveWz(json.writeValueAsString(body), SUPERVISOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRADE_DOCUMENT_LINE_MISMATCH"));
        assertThat(jdbc.queryForObject("SELECT warehouse_id::text FROM stock_documents WHERE id = ?::uuid",
                String.class, doc)).isEqualTo(wh);
        assertThat(docStatus(doc)).isEqualTo("DRAFT");
    }

    @Test
    void aWzOfAnOrderCannotBecomeAnotherDocumentType() throws Exception {
        String p = product("LS-12", null);
        batch(p, 5, "B1", null, "1.00");
        String order = confirmed(line(p, null, 5, "5.00", "null"));
        String doc = issued(order);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", doc);
        body.put("warehouseCode", whCode());
        body.put("date", java.time.LocalDate.now(com.marianciuc.nexifly.commons.time.NexlifyTime.ZONE).toString());
        body.put("lines", List.of(Map.of("id", "l1", "productId", p, "batchNo", "B1", "quantity", 1, "price", "0")));
        body.put("costs", List.of());
        body.put("type", "RW");
        body.put("reason", "DAMAGE");
        saveWz(json.writeValueAsString(body), SUPERVISOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRADE_DOCUMENT_LINE_MISMATCH"));
    }

    @Test
    void clientCannotCreateLinkedDocumentByPostingOrderLineId() throws Exception {
        String p = product("LS-13", null);
        batch(p, 10, "B1", null, "1.00");
        String order = confirmed(line(p, null, 5, "5.00", "null"));
        String ol = orderLines(order).getFirst();
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("id", "l1");
        l.put("productId", p);
        l.put("batchNo", "B1");
        l.put("quantity", 2);
        l.put("price", "0");
        l.put("orderLineId", ol);
        String plain = wzBody(null, List.of(l)).replace("\"id\":null,", "");
        JsonNode saved = tree(saveWz(plain, SUPERVISOR).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
        String id = saved.get("id").asString();
        assertThat(jdbc.queryForObject("SELECT sales_order_id FROM stock_documents WHERE id = ?::uuid", UUID.class, id))
                .isNull();
        assertThat(docLines(id).getFirst().get("order_line_id")).isNull();

        postWz(plain.replace("{\"type\"", "{\"id\":\"" + id + "\",\"type\""), SUPERVISOR).andExpect(status().isOk());
        assertThat(docLines(id).getFirst().get("order_line_id")).isNull();
        assertThat(issuedBase(ol)).isZero();
        assertThat(orderStatus(order)).isEqualTo("CONFIRMED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM trade_line_facts WHERE company_id = ?", Integer.class,
                company)).isZero();
    }

    @Test
    void postFailureForStockRollsBackOrderCounters() throws Exception {
        String p = product("LS-14", null);
        batch(p, 10, "B1", null, "1.00");
        String order = confirmed(line(p, null, 10, "5.00", "null"));
        String ol = orderLines(order).getFirst();
        String doc = issued(order);
        jdbc.update("UPDATE batches SET on_hand = 3 WHERE batch_no = 'B1' AND seller_company_id = ?", company);

        postWz(wzBody(doc, 10), SUPERVISOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("DOCUMENT_INVALID"));

        assertThat(docStatus(doc)).isEqualTo("DRAFT");
        assertThat(issuedBase(ol)).isZero();
        assertThat(orderStatus(order)).isEqualTo("CONFIRMED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM trade_line_facts WHERE company_id = ?", Integer.class,
                company)).isZero();
        assertThat(events("DirectSaleIssued", doc)).isEmpty();
        assertThat(onHandOf("B1")).isEqualTo(3);
    }

    @Test
    void planDocumentLimitMessageIsTheOrdinaryOne() throws Exception {
        String p = product("LS-15", null);
        batch(p, 10, "B1", null, "1.00");
        String order = confirmed(line(p, null, 5, "5.00", "null"));
        String doc = issued(order);
        jdbc.update("""
                INSERT INTO plan_usage (company_id, period, documents) VALUES (?, ?, 50)
                ON CONFLICT (company_id, period) DO UPDATE SET documents = 50""", company,
                java.time.YearMonth.now(com.marianciuc.nexifly.commons.time.NexlifyTime.ZONE).toString());

        postWz(wzBody(doc, 5), SUPERVISOR).andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("PLAN_LIMIT_EXCEEDED"));

        assertThat(docStatus(doc)).isEqualTo("DRAFT");
        assertThat(orderStatus(order)).isEqualTo("CONFIRMED");
        assertThat(issuedBase(orderLines(order).getFirst())).isZero();
        assertThat(onHandOf("B1")).isEqualTo(10);
    }

    // ------------------------------------------------------------------------------------------------ helpers

    String whCode() {
        return jdbc.queryForObject("SELECT code FROM warehouses WHERE id = ?::uuid", String.class, wh);
    }

    int onHandOf(String batchNo) {
        return jdbc.queryForObject("SELECT on_hand FROM batches WHERE batch_no = ? AND seller_company_id = ?",
                Integer.class, batchNo, company);
    }

}
