package com.marianciuc.nexifly.inventory.trade.purchase;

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
class PurchaseDocumentListenerIT extends PurchaseReceiveItBase {

    @Test
    void partialPostMovesToPartiallyReceived() throws Exception {
        String p = product("PL-1");
        String order = sent(line(p, 10, "5.00"));
        String ol = orderLines(order).getFirst();
        postAll(received(order), "B", 4);
        assertThat(receivedBase(ol)).isEqualTo(4);
        assertThat(orderStatus(order)).isEqualTo("PARTIALLY_RECEIVED");
        assertThat(factSum(ol)).isEqualByComparingTo("20.00");
        assertThat(onHandOf("B1")).isEqualTo(4);
        Map<String, Object> fact = jdbc.queryForMap("""
                SELECT kind, base_quantity, cost_net, counterparty_id::text AS cp, warehouse_id::text AS wh
                FROM trade_line_facts WHERE order_id = ?::uuid""", order);
        assertThat(fact).containsEntry("kind", "PURCHASE").containsEntry("base_quantity", 4).containsEntry("cp", supplier)
                .containsEntry("wh", wh);
        assertThat(fact.get("cost_net")).isNull();
        // the rest is received by a second PZ
        postAll(received(order), "C", 6);
        assertThat(orderStatus(order)).isEqualTo("RECEIVED");
        assertThat(factSum(ol)).isEqualByComparingTo("50.00");
    }

    @Test
    void directPurchaseReceivedPayloadsMatchTheSchema() throws Exception {
        TradeEventSchema schema = TradeEventSchema.load();
        String p = product("PL-C1");
        String order = sent(line(p, 10, "5.00"));
        String doc = received(order);
        postAll(doc, "B", 4);
        storno(doc, SUPERVISOR).andExpect(status().isNoContent());

        List<JsonNode> events = events("DirectPurchaseReceived", doc);
        assertThat(events).hasSize(2);
        for (JsonNode e : events) {
            assertThat(schema.validate("DirectPurchaseReceived", e)).isEmpty();
            assertThat(e.has("orderId")).isFalse();
            assertThat(e.has("sellerCompanyId")).isFalse();
        }
        assertThat(events.get(0).get("reversal").asBoolean()).isFalse();
        assertThat(events.get(1).get("reversal").asBoolean()).isTrue();
    }

    @Test
    void purchaseEventCarriesOrderDatesAndName() throws Exception {
        String order = sent(line(product("PL-D1"), 10, "5.00"));
        jdbc.update("""
                UPDATE purchase_orders SET order_date = DATE '2026-11-12', sent_at = TIMESTAMPTZ '2026-11-13T09:00:00Z',
                    expected_date = DATE '2026-11-20' WHERE id = ?::uuid""", order);
        String name = jdbc.queryForObject("SELECT cp_name FROM purchase_orders WHERE id = ?::uuid", String.class, order);
        assertThat(name).isNotBlank();
        String doc = received(order);
        postAll(doc, "B", 4);
        storno(doc, SUPERVISOR).andExpect(status().isNoContent());

        List<JsonNode> events = events("DirectPurchaseReceived", doc);
        assertThat(events).hasSize(2);
        for (JsonNode e : events) {
            assertThat(e.get("counterpartyName").asString()).isEqualTo(name);
            assertThat(e.get("purchaseOrderDate").asString()).isEqualTo("2026-11-12");
            assertThat(java.time.Instant.parse(e.get("purchaseOrderSentAt").asString()))
                    .isEqualTo(java.time.Instant.parse("2026-11-13T09:00:00Z"));
            assertThat(e.get("expectedDate").asString()).isEqualTo("2026-11-20");
        }
    }

    @Test
    void unsentOrderHasNullSentAt() throws Exception {
        TradeEventSchema schema = TradeEventSchema.load();
        String order = sent(line(product("PL-D2"), 10, "5.00"));
        String doc = received(order);
        jdbc.update("UPDATE purchase_orders SET sent_at = NULL, expected_date = NULL WHERE id = ?::uuid", order);
        postAll(doc, "B", 4);

        JsonNode e = events("DirectPurchaseReceived", doc).getFirst();
        assertThat(e.has("purchaseOrderSentAt")).isTrue();
        assertThat(e.get("purchaseOrderSentAt").isNull()).isTrue();
        assertThat(e.get("expectedDate").isNull()).isTrue();
        assertThat(schema.validate("DirectPurchaseReceived", e)).isEmpty();
    }

    @Test
    void overReceiptIsAllowedAndShownAsOverReceivedBase() throws Exception {
        String p = product("PL-2");
        String order = sent(line(p, 10, "5.00"));
        String ol = orderLines(order).getFirst();
        String doc = received(order);
        postPz(pzBody(doc, "B", true, 15), SUPERVISOR).andExpect(status().isOk());
        assertThat(orderStatus(order)).isEqualTo("RECEIVED");
        assertThat(receivedBase(ol)).isEqualTo(15);
        assertThat(factSum(ol)).isEqualByComparingTo("75.00"); // uncapped: valued at the order price
        mvc.perform(as(get(PO + "/" + order), company, ADMIN, "")).andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].overReceivedBase").value(5))
                .andExpect(jsonPath("$.lines[0].receivedBase").value(15));
    }

    @Test
    void cartonLineReceivedIsCountedInBase() throws Exception {
        String p = product("PL-3");
        carton(p, 12);
        String order = sent(line(p, "karton", 2, "24.00"));
        String ol = orderLines(order).getFirst();
        String doc = received(order);
        List<Map<String, Object>> lines = List.of(new LinkedHashMap<>(Map.of("id", "l1", "productId", p,
                "batchNo", "B1", "quantity", 18, "price", "2.00")));
        postPz(pzBody(doc, lines), SUPERVISOR).andExpect(status().isOk());
        assertThat(receivedBase(ol)).isEqualTo(18);
        assertThat(orderStatus(order)).isEqualTo("PARTIALLY_RECEIVED");
        assertThat(factSum(ol)).isEqualByComparingTo("36.00");
    }

    @Test
    void stornoReducesReceivedAndKeepsClosedOrderClosed() throws Exception {
        String p = product("PL-4");
        String order = sent(line(p, 10, "5.00"));
        String ol = orderLines(order).getFirst();
        String first = received(order);
        postAll(first, "B", 4);
        String second = received(order);
        postAll(second, "C", 3);
        verb(order, "close").andExpect(status().isOk());
        assertThat(orderStatus(order)).isEqualTo("CLOSED");

        storno(second, SUPERVISOR).andExpect(status().isNoContent());

        assertThat(receivedBase(ol)).isEqualTo(4);
        assertThat(orderStatus(order)).isEqualTo("CLOSED");
        assertThat(factSum(ol)).isEqualByComparingTo("20.00");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM trade_line_facts WHERE order_id = ?::uuid AND reversed_at IS NOT NULL",
                Integer.class, order)).isEqualTo(1);

        // an open order goes back down
        String open = sent(line(p, 10, "5.00"));
        String d = received(open);
        postAll(d, "D", 10);
        assertThat(orderStatus(open)).isEqualTo("RECEIVED");
        storno(d, SUPERVISOR).andExpect(status().isNoContent());
        assertThat(orderStatus(open)).isEqualTo("SENT");
        assertThat(receivedBase(orderLines(open).getFirst())).isZero();
    }

    @Test
    void stornoRefusedForConsumedBatchLeavesOrderAsIs() throws Exception {
        String p = product("PL-5");
        String order = sent(line(p, 10, "5.00"));
        String ol = orderLines(order).getFirst();
        String doc = received(order);
        postAll(doc, "B", 10);
        jdbc.update("UPDATE batches SET on_hand = 3 WHERE seller_company_id = ? AND batch_no = 'B1'", company);

        storno(doc, SUPERVISOR).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BATCH_ALREADY_CONSUMED"));

        assertThat(docStatus(doc)).isEqualTo("POSTED");
        assertThat(receivedBase(ol)).isEqualTo(10);
        assertThat(orderStatus(order)).isEqualTo("RECEIVED");
        assertThat(factSum(ol)).isEqualByComparingTo("50.00");
        assertThat(events("DirectPurchaseReceived", doc)).hasSize(1);
    }

    @Test
    void pzWithForeignProductIs422() throws Exception {
        String p = product("PL-6");
        String other = product("PL-6B");
        String order = sent(line(p, 5, "5.00"));
        String doc = received(order);
        List<Map<String, Object>> lines = List.of(new LinkedHashMap<>(Map.of("id", "l1", "productId", other,
                "batchNo", "B9", "quantity", 1, "price", "1.00")));
        savePz(pzBody(doc, lines), SUPERVISOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRADE_DOCUMENT_PRODUCT_NOT_IN_ORDER"));
        postPz(pzBody(doc, lines), SUPERVISOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRADE_DOCUMENT_PRODUCT_NOT_IN_ORDER"));
        assertThat(docStatus(doc)).isEqualTo("DRAFT");
        assertThat(batchCount()).isZero();
    }

    @Test
    void lineOfAnotherOrderOrCompanyIs422() throws Exception {
        String p = product("PL-7");
        String order = sent(line(p, 5, "5.00"));
        String otherOrder = sent(line(p, 5, "5.00"));
        String doc = received(order);
        Map<String, Object> l = new LinkedHashMap<>(Map.of("id", "l1", "productId", p, "batchNo", "B1", "quantity", 1,
                "price", "1.00"));
        l.put("orderLineId", orderLines(otherOrder).getFirst());
        savePz(pzBody(doc, List.of(l)), SUPERVISOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRADE_DOCUMENT_LINE_MISMATCH"));
        postPz(pzBody(doc, List.of(l)), SUPERVISOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRADE_DOCUMENT_LINE_MISMATCH"));

        // another company's order line
        UUID mine = company;
        String myWh = wh;
        String mySupplier = supplier;
        company = UUID.randomUUID();
        wh = warehouse(company);
        supplier = supplier("");
        String foreignLine = orderLines(sent(line(product("PL-7X"), 5, "5.00"))).getFirst();
        company = mine;
        wh = myWh;
        supplier = mySupplier;
        l.put("orderLineId", foreignLine);
        savePz(pzBody(doc, List.of(l)), SUPERVISOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRADE_DOCUMENT_LINE_MISMATCH"));
        postPz(pzBody(doc, List.of(l)), SUPERVISOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRADE_DOCUMENT_LINE_MISMATCH"));
        assertThat(docStatus(doc)).isEqualTo("DRAFT");
    }

    @Test
    void lineWithoutOrderLineIdTakesTheOnlyLineOfItsProductAndIsAmbiguousOtherwise() throws Exception {
        String p = product("PL-8");
        String single = sent(line(p, 5, "5.00"));
        String doc = received(single);
        savePz(pzBody(doc, List.of(Map.of("id", "x9", "productId", p, "batchNo", "B1", "quantity", 2, "price", "1.00"))),
                SUPERVISOR).andExpect(status().isOk());
        assertThat(docLines(doc).getFirst()).containsEntry("order_line_id", orderLines(single).getFirst());

        String twice = sent(line(p, 5, "5.00"), line(p, 5, "6.00"));
        String doc2 = received(twice);
        savePz(pzBody(doc2, List.of(Map.of("id", "x9", "productId", p, "batchNo", "B1", "quantity", 2, "price", "1.00"))),
                SUPERVISOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRADE_DOCUMENT_LINE_MISMATCH"));
    }

    @Test
    void orderDraftCannotMoveToAnotherWarehouse() throws Exception {
        String p = product("PL-10");
        String doc = received(sent(line(p, 5, "5.00")));
        String other = jdbc.queryForObject("SELECT code FROM warehouses WHERE id = ?::uuid", String.class,
                warehouse(company));
        Map<String, Object> body = json.readValue(pzBody(doc, "B", true, 1), new tools.jackson.core.type.TypeReference<>() {
        });
        body.put("warehouseCode", other);
        savePz(json.writeValueAsString(body), SUPERVISOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRADE_DOCUMENT_LINE_MISMATCH"));
        postPz(json.writeValueAsString(body), SUPERVISOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRADE_DOCUMENT_LINE_MISMATCH"));
        assertThat(jdbc.queryForObject("SELECT warehouse_id::text FROM stock_documents WHERE id = ?::uuid",
                String.class, doc)).isEqualTo(wh);
        assertThat(docStatus(doc)).isEqualTo("DRAFT");
    }

    @Test
    void aPzOfAnOrderCannotBecomeAnotherDocumentType() throws Exception {
        String p = product("PL-9");
        String doc = received(sent(line(p, 5, "5.00")));
        Map<String, Object> body = json.readValue(pzBody(doc, "B", true, 1), new tools.jackson.core.type.TypeReference<>() {
        });
        body.put("type", "PW");
        savePz(json.writeValueAsString(body), SUPERVISOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRADE_DOCUMENT_LINE_MISMATCH"));
    }

    @Test
    void reversalEventHasNegatedLinesAndNoOrderId() throws Exception {
        String p = product("PL-10");
        String order = sent(line(p, 10, "7.50"));
        String doc = received(order);
        postAll(doc, "B", 4);
        storno(doc, SUPERVISOR).andExpect(status().isNoContent());

        List<JsonNode> events = events("DirectPurchaseReceived", doc);
        assertThat(events).hasSize(2);
        JsonNode posted = events.get(0);
        JsonNode reversed = events.get(1);
        assertThat(posted.get("reversal").asBoolean()).isFalse();
        assertThat(posted.get("purchaseOrderId").asString()).isEqualTo(order);
        assertThat(posted.get("purchaseOrderNumber").asString()).startsWith("ZZ/");
        assertThat(posted.get("counterpartyId").asString()).isEqualTo(supplier);
        assertThat(posted.get("companyId").asString()).isEqualTo(company.toString());
        assertThat(posted.get("warehouseId").asString()).isEqualTo(wh);
        assertThat(posted.get("documentId").asString()).isEqualTo(doc);
        assertThat(posted.get("documentNumber").asString()).startsWith("PZ/");
        assertThat(posted.get("postedAt").asString()).isNotBlank();
        JsonNode line = posted.get("lines").get(0);
        assertThat(line.get("productId").asString()).isEqualTo(p);
        assertThat(line.get("quantity").asInt()).isEqualTo(4);
        assertThat(new BigDecimal(line.get("amountNet").asString())).isEqualByComparingTo("30.00");

        assertThat(reversed.get("reversal").asBoolean()).isTrue();
        String cancelledAt = jdbc.queryForObject("SELECT to_char(cancelled_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS') FROM stock_documents WHERE id = ?::uuid",
                String.class, doc);
        assertThat(reversed.get("postedAt").asString()).startsWith(cancelledAt);
        JsonNode back = reversed.get("lines").get(0);
        assertThat(back.get("quantity").asInt()).isEqualTo(-4);
        assertThat(new BigDecimal(back.get("amountNet").asString())).isEqualByComparingTo("-30.00");
        for (JsonNode e : events) {
            assertThat(e.has("orderId")).isFalse();
            assertThat(e.has("sellerCompanyId")).isFalse();
        }
    }

    @Test
    void lastPurchasePriceUsesPostedFacts() throws Exception {
        String p = product("PL-11");
        String order = sent(line(p, 10, "7.50"));
        postAll(received(order), "B", 10);
        String next = draft(line(p, null, 3, "null"));
        mvc.perform(as(get(PO + "/" + next), company, ADMIN, "")).andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].netPrice").value(7.5));
    }

    @Test
    void postingAPzOfAClosedOrderIs409AndRollsEverythingBack() throws Exception {
        String p = product("PL-12");
        String order = sent(line(p, 10, "5.00"));
        String ol = orderLines(order).getFirst();
        postAll(received(order), "B", 4);
        String second = received(order);
        // close is refused while the draft exists, so the state is forced
        jdbc.update("UPDATE purchase_orders SET status = 'CLOSED' WHERE id = ?::uuid", order);
        int batches = batchCount();
        int onHand = onHandOf("B1");

        postPz(pzBody(second, "C", true, 6), SUPERVISOR).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_ORDER_INVALID_TRANSITION"));

        assertThat(batchCount()).isEqualTo(batches);
        assertThat(onHandOf("B1")).isEqualTo(onHand);
        assertThat(docStatus(second)).isEqualTo("DRAFT");
        assertThat(receivedBase(ol)).isEqualTo(4);
        assertThat(orderStatus(order)).isEqualTo("CLOSED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM trade_line_facts WHERE order_line_id = ?::uuid",
                Integer.class, ol)).isEqualTo(1);
        assertThat(events("DirectPurchaseReceived", second)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id = ?::uuid", Integer.class,
                second)).isZero();
    }

    @Test
    void closeWithOpenPzDraftIs409() throws Exception {
        String order = sent(line(product("PL-13"), 10, "5.00"));
        postAll(received(order), "B", 4);
        received(order);
        verb(order, "close").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_ORDER_OPEN_DOCUMENT"));
        verb(order, "cancel").andExpect(status().isConflict());
        assertThat(orderStatus(order)).isEqualTo("PARTIALLY_RECEIVED");
    }

    @Test
    void factAmountIsTheBookedValueOfThePzLine() throws Exception {
        String p = product("PL-14");
        String order = sent(line(p, 3, "3.3333"));
        String ol = orderLines(order).getFirst();
        List<String> amounts = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            String d = received(order);
            postAll(d, "R" + i + "-", 1);
            amounts.add(events("DirectPurchaseReceived", d).getFirst().get("lines").get(0).get("amountNet").asString());
            BigDecimal stock = jdbc.queryForObject(
                    "SELECT on_hand * unit_cost FROM batches WHERE seller_company_id = ? AND batch_no = ?",
                    BigDecimal.class, company, "R" + i + "-1");
            assertThat(stock).isEqualByComparingTo(amounts.get(i));
        }
        assertThat(amounts).containsExactly("3.33", "3.33", "3.33");
        assertThat(factSum(ol)).isEqualByComparingTo("9.99");
        // a reversed receipt drops out and a re-receipt books its own value
        storno(jdbc.queryForObject("SELECT id::text FROM stock_documents WHERE purchase_order_id = ?::uuid AND number LIKE 'PZ%' ORDER BY number LIMIT 1",
                String.class, order), SUPERVISOR).andExpect(status().isNoContent());
        assertThat(factSum(ol)).isEqualByComparingTo("6.66");
        postAll(received(order), "RX-", 1);
        assertThat(factSum(ol)).isEqualByComparingTo("9.99");
        assertThat(receivedBase(ol)).isEqualTo(3);
    }

    @Test
    void supervisorTypedPzPriceBecomesTheFactAndTheNextProposedPrice() throws Exception {
        String p = product("PL-15");
        String order = sent(line(p, 10, "7.0000"));
        String ol = orderLines(order).getFirst();
        String doc = received(order);
        postPz(pzBody(doc, List.of(new LinkedHashMap<>(Map.of("id", "l1", "productId", p, "batchNo", "B1",
                "quantity", 4, "price", "7.5000")))), SUPERVISOR).andExpect(status().isOk());
        assertThat(factSum(ol)).isEqualByComparingTo("30.00");
        assertThat(new BigDecimal(events("DirectPurchaseReceived", doc).getFirst().get("lines").get(0).get("amountNet")
                .asString())).isEqualByComparingTo("30.00");
        String next = draft(line(p, null, 3, "null"));
        mvc.perform(as(get(PO + "/" + next), company, ADMIN, "")).andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].netPrice").value(7.5));
    }
}
