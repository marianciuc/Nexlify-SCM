package com.marianciuc.nexifly.inventory.trade.purchase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

@Tag("integration")
class PurchaseReceiveIT extends PurchaseReceiveItBase {

    @Test
    void receiveCreatesDraftWithOrderPricesUnitsAndLineIds() throws Exception {
        String a = product("RC-1");
        String b = product("RC-1B");
        carton(a, 12);
        String body = body(line(a, "karton", 2, "24.00"), line(b, 5, "3.50")).replace("\"lines\"",
                "\"supplierRef\":\"FV/9\",\"lines\"");
        String order = json.readTree(create(body).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString()).get("id").asString();
        verb(order, "send").andExpect(status().isOk());
        List<String> ol = orderLines(order);

        String doc = received(order);

        Map<String, Object> d = jdbc.queryForMap("""
                SELECT type, status, purchase_order_id::text AS po, counterparty_id::text AS cp, trade_order_no,
                       supplier_name, supplier_doc_no, sales_order_id, counterparty AS cp_text
                FROM stock_documents WHERE id = ?::uuid""", doc);
        assertThat(d).containsEntry("type", "PZ").containsEntry("status", "DRAFT").containsEntry("po", order)
                .containsEntry("cp", supplier).containsEntry("supplier_name", "Dostawca")
                .containsEntry("cp_text", "Dostawca")
                .containsEntry("supplier_doc_no", "FV/9");
        assertThat(d.get("sales_order_id")).isNull();
        assertThat(d.get("trade_order_no").toString()).startsWith("ZZ/");
        List<Map<String, Object>> lines = docLines(doc);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM stock_document_lines WHERE document_id = ?::uuid AND product_name = ''""",
                Integer.class, doc)).as("a draft made from an order names its products").isZero();
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).containsEntry("unit", "karton").containsEntry("quantity", 2)
                .containsEntry("order_line_id", ol.get(0)).containsEntry("product", a).containsEntry("batch_no", "");
        assertThat((BigDecimal) lines.get(0).get("price")).isEqualByComparingTo("24.00");
        assertThat(lines.get(1)).containsEntry("quantity", 5).containsEntry("order_line_id", ol.get(1));
        assertThat((BigDecimal) lines.get(1).get("price")).isEqualByComparingTo("3.50");
        assertThat(orderStatus(order)).isEqualTo("SENT"); // a draft receives nothing
    }

    @Test
    void remainderThatIsNotWholeCartonsIsProposedInBaseUnitsAtTheBasePrice() throws Exception {
        String a = product("RC-2");
        carton(a, 12);
        String order = sent(line(a, "karton", 2, "24.00"));
        String first = received(order);
        // 18 pieces of 24, typed in the base unit
        postPz(pzBody(first, List.of(new LinkedHashMap<>(Map.of("id", "l1", "productId", a, "batchNo", "B1",
                "quantity", 18, "price", "2.00")))), SUPERVISOR).andExpect(status().isOk());
        String second = received(order);
        List<Map<String, Object>> lines = docLines(second);
        assertThat(lines).hasSize(1);
        assertThat(lines.getFirst()).containsEntry("unit", "szt.").containsEntry("quantity", 6);
        assertThat((BigDecimal) lines.getFirst().get("price")).isEqualByComparingTo("2.00");
    }

    @Test
    void secondReceiveWhileDraftOpenIs409() throws Exception {
        String order = sent(line(product("RC-3"), 5, "2.00"));
        received(order);
        receive(order, company, SUPERVISOR).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_ORDER_OPEN_DOCUMENT"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_documents WHERE purchase_order_id = ?::uuid",
                Integer.class, order)).isEqualTo(1);
    }

    @Test
    void fullyReceivedOrderIs409NothingToReceive() throws Exception {
        String order = sent(line(product("RC-4"), 5, "2.00"));
        postAll(received(order), "B", 5);
        assertThat(orderStatus(order)).isEqualTo("RECEIVED");
        receive(order, company, SUPERVISOR).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_ORDER_NOTHING_TO_RECEIVE"));
    }

    @Test
    void onlyLinesWithARemainderAreProposed() throws Exception {
        String a = product("RC-5");
        String b = product("RC-5B");
        String order = sent(line(a, 5, "2.00"), line(b, 4, "3.00"));
        List<String> ol = orderLines(order);
        postAll(received(order), "B", 5, 1);
        List<Map<String, Object>> lines = docLines(received(order));
        assertThat(lines).hasSize(1);
        assertThat(lines.getFirst()).containsEntry("order_line_id", ol.get(1)).containsEntry("quantity", 3);
    }

    @Test
    void onlyASentOrderCanBeReceived() throws Exception {
        String p = product("RC-6");
        String draft = draft(line(p, 5, "2.00"));
        receive(draft, company, SUPERVISOR).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_ORDER_INVALID_TRANSITION"));
        String cancelled = sent(line(p, 5, "2.00"));
        verb(cancelled, "cancel").andExpect(status().isOk());
        receive(cancelled, company, SUPERVISOR).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_ORDER_INVALID_TRANSITION"));
        String closed = sent(line(p, 5, "2.00"));
        postAll(received(closed), "B", 2);
        verb(closed, "close").andExpect(status().isOk());
        receive(closed, company, SUPERVISOR).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_ORDER_INVALID_TRANSITION"));
    }

    @Test
    void archivedSupplierCannotBeReceivedFrom() throws Exception {
        String order = sent(line(product("RC-7"), 5, "2.00"));
        jdbc.update("UPDATE counterparties SET status = 'ARCHIVED' WHERE id = ?::uuid", supplier);
        receive(order, company, SUPERVISOR).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("COUNTERPARTY_ARCHIVED"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_documents WHERE purchase_order_id = ?::uuid",
                Integer.class, order)).isZero();
    }

    @Test
    void operatorDraftViewHasNoPricesAndKeepsThemOnPost() throws Exception {
        String a = product("RC-8");
        carton(a, 12);
        String order = sent(line(a, "karton", 2, "24.00"));
        String doc = received(order);

        assertThat(leaks(read(PO + "/" + order, OPERATOR), "order")).isEmpty();
        assertThat(leaks(read(PO, OPERATOR), "list")).isEmpty();
        JsonNode draftView = read(DOCS + "/" + doc, OPERATOR);
        assertThat(leaks(draftView, "draft")).isEmpty();
        assertThat(draftView.get("lines").get(0).get("quantity").asInt()).isEqualTo(2);

        // the operator types batches and quantities; the price is omitted, then zero: the stored order price stays
        savePz(pzBody(doc, "B", false, 2), OPERATOR).andExpect(status().isOk());
        assertThat((BigDecimal) docLines(doc).getFirst().get("price")).isEqualByComparingTo("24.00");
        List<Map<String, Object>> zero = List.of(new LinkedHashMap<>(Map.of("id", "l1", "productId", a, "unit", "karton",
                "batchNo", "B1", "quantity", 2, "price", "0")));
        savePz(pzBody(doc, zero), OPERATOR).andExpect(status().isOk());
        assertThat((BigDecimal) docLines(doc).getFirst().get("price")).isEqualByComparingTo("24.00");

        postPz(pzBody(doc, "B", false, 2), OPERATOR).andExpect(status().isOk());

        assertThat(docStatus(doc)).isEqualTo("POSTED");
        assertThat(jdbc.queryForObject("SELECT unit_cost FROM batches WHERE seller_company_id = ? AND batch_no = 'B1'",
                BigDecimal.class, company)).isEqualByComparingTo("2.00");
        assertThat(jdbc.queryForObject("SELECT price FROM stock_document_lines WHERE document_id = ?::uuid",
                BigDecimal.class, doc)).isEqualByComparingTo("2.00");
        assertThat(factSum(orderLines(order).getFirst())).isEqualByComparingTo("48.00");
        assertThat(leaks(read(DOCS + "/" + doc, OPERATOR), "posted")).isEmpty();
    }

    @Test
    void operatorSplittingALineIntoTwoBatchesKeepsTheOrderPrice() throws Exception {
        String a = product("RC-9");
        carton(a, 12);
        String order = sent(line(a, "karton", 4, "24.00"));
        String ol = orderLines(order).getFirst();
        String doc = received(order);
        List<Map<String, Object>> lines = List.of(
                new LinkedHashMap<>(Map.of("id", "l1", "productId", a, "unit", "karton", "batchNo", "S1", "quantity", 1,
                        "orderLineId", ol)),
                new LinkedHashMap<>(Map.of("id", "x2", "productId", a, "unit", "karton", "batchNo", "S2", "quantity", 3,
                        "orderLineId", ol)));

        savePz(pzBody(doc, lines), OPERATOR).andExpect(status().isOk());
        assertThat(docLines(doc)).hasSize(2).allSatisfy(l -> {
            assertThat((BigDecimal) l.get("price")).isEqualByComparingTo("24.00");
            assertThat(l.get("order_line_id")).isEqualTo(ol);
        });
        postPz(pzBody(doc, lines), OPERATOR).andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT unit_cost FROM batches WHERE seller_company_id = ? AND batch_no = 'S1'",
                BigDecimal.class, company)).isEqualByComparingTo("2.00");
        assertThat(jdbc.queryForObject("SELECT unit_cost FROM batches WHERE seller_company_id = ? AND batch_no = 'S2'",
                BigDecimal.class, company)).isEqualByComparingTo("2.00");
        assertThat(onHandOf("S1")).isEqualTo(12);
        assertThat(onHandOf("S2")).isEqualTo(36);
        assertThat(receivedBase(ol)).isEqualTo(48);
        assertThat(factSum(ol)).isEqualByComparingTo("96.00");
        assertThat(orderStatus(order)).isEqualTo("RECEIVED");
    }

    @Test
    void supplierMismatchIsImpossibleBecauseSupplierComesFromOrder() throws Exception {
        String order = sent(line(product("RC-10"), 5, "2.00"));
        String other = supplier("");
        String doc = received(order);
        Map<String, Object> body = json.readValue(pzBody(doc, "B", true, 5), new tools.jackson.core.type.TypeReference<>() {
        });
        body.put("counterpartyId", other);
        savePz(json.writeValueAsString(body), SUPERVISOR).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT counterparty_id::text FROM stock_documents WHERE id = ?::uuid",
                String.class, doc)).isEqualTo(supplier);
        postPz(json.writeValueAsString(body), SUPERVISOR).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT counterparty_id::text FROM stock_documents WHERE id = ?::uuid",
                String.class, doc)).isEqualTo(supplier);
        assertThat(jdbc.queryForObject("SELECT counterparty_id::text FROM trade_line_facts WHERE order_id = ?::uuid",
                String.class, order)).isEqualTo(supplier);
    }

    @Test
    void foreignOrderIs404() throws Exception {
        String order = sent(line(product("RC-11"), 5, "2.00"));
        receive(order, UUID.randomUUID(), SUPERVISOR).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PURCHASE_ORDER_NOT_FOUND"));
        receive("not-a-uuid", company, SUPERVISOR).andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_documents WHERE purchase_order_id = ?::uuid",
                Integer.class, order)).isZero();
    }

    @Test
    void rolesWithoutDocRoleAreForbidden() throws Exception {
        String order = sent(line(product("RC-12"), 5, "2.00"));
        receive(order, company, "SALES_MANAGER").andExpect(status().isForbidden());
        receive(order, company, BUYER).andExpect(status().isForbidden());
        receive(order, company, OPERATOR).andExpect(status().isCreated());
    }

    @Test
    void nonExactBasePriceIsProposedAtFourDecimalsAndPosts() throws Exception {
        String a = product("RC-13");
        carton(a, 12);
        String order = sent(line(a, "karton", 1, "10.00"));
        String ol = orderLines(order).getFirst();
        postPz(pzBody(received(order), List.of(new LinkedHashMap<>(Map.of("id", "l1", "productId", a, "batchNo", "B1",
                "quantity", 7, "price", "0.8333")))), SUPERVISOR).andExpect(status().isOk());
        String second = received(order);
        List<Map<String, Object>> lines = docLines(second);
        assertThat(lines.getFirst()).containsEntry("unit", "szt.").containsEntry("quantity", 5);
        assertThat((BigDecimal) lines.getFirst().get("price")).isEqualByComparingTo("0.8333");
        postPz(pzBody(second, "C", false, 5), OPERATOR).andExpect(status().isOk());
        assertThat(receivedBase(ol)).isEqualTo(12);
        assertThat(orderStatus(order)).isEqualTo("RECEIVED");
        assertThat(jdbc.queryForObject("SELECT unit_cost FROM batches WHERE seller_company_id = ? AND batch_no = 'C1'",
                BigDecimal.class, company)).isEqualByComparingTo("0.83");
    }

    /** Two products on two order lines with different prices; returns {orderId, lineA, lineB, productA, productB, doc}. */
    private String[] twoLineReceipt() throws Exception {
        String a = product("RC-14A");
        String b = product("RC-14B");
        jdbc.update("UPDATE products SET gtin = '5901234123457' WHERE id = ?::uuid", b);
        String order = sent(line(a, 5, "24.00"), line(b, 5, "5.00"));
        List<String> ol = orderLines(order);
        return new String[] {order, ol.get(0), ol.get(1), a, b, received(order)};
    }

    private BigDecimal priceOfLine(String doc, String orderLine) {
        return jdbc.queryForObject("SELECT price FROM stock_document_lines WHERE document_id = ?::uuid AND order_line_id = ?::uuid ORDER BY line_no LIMIT 1",
                BigDecimal.class, doc, orderLine);
    }

    @Test
    void operatorCannotMoveAStoredPriceToAnotherOrderLine() throws Exception {
        String[] r = twoLineReceipt();
        String doc = r[5];
        // l1 stands for product A (price 24.00); the input claims B's order line and B's GTIN with no product id
        Map<String, Object> l1 = new LinkedHashMap<>(Map.of("id", "l1", "productId", "", "gtin", "5901234123457",
                "batchNo", "B1", "quantity", 1, "orderLineId", r[2]));
        Map<String, Object> l2 = new LinkedHashMap<>(Map.of("id", "l2", "productId", r[4], "batchNo", "B2", "quantity", 1,
                "orderLineId", r[2]));
        int code = savePz(pzBody(doc, List.of(l1, l2)), OPERATOR).andReturn().getResponse().getStatus();
        assertThat(code).isIn(200, 422);
        for (Map<String, Object> line : docLines(doc)) {
            if (r[2].equals(line.get("order_line_id"))) {
                assertThat((BigDecimal) line.get("price")).isEqualByComparingTo("5.00");
            }
        }
        // product A's price (24.00) is never seen on a line of another order line
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_document_lines WHERE document_id = ?::uuid AND price = 24 AND (order_line_id IS NULL OR order_line_id <> ?::uuid)",
                Integer.class, doc, r[1])).isZero();
    }

    @Test
    void operatorNamingOrderLineBOnAProductALineIs422() throws Exception {
        String[] r = twoLineReceipt();
        Map<String, Object> l1 = new LinkedHashMap<>(Map.of("id", "l1", "productId", r[3], "batchNo", "B1", "quantity", 1,
                "orderLineId", r[2]));
        savePz(pzBody(r[5], List.of(l1)), OPERATOR).andExpect(status().isUnprocessableContent());
        assertThat(docLines(r[5])).hasSize(2);
        assertThat(priceOfLine(r[5], r[1])).isEqualByComparingTo("24.00");
    }

    @Test
    void operatorOnPlainPzNamingAnOrderLineIdStillGetsPriceRequired() throws Exception {
        String a = product("RC-15");
        String order = sent(line(a, 5, "2.00"));
        String orderLine = orderLines(order).getFirst();
        Map<String, Object> plain = new LinkedHashMap<>(Map.of("id", "l1", "productId", a, "batchNo", "P1", "quantity", 2,
                "price", "3.00"));
        String saved = json.readTree(savePz(pzBody(null, List.of(plain)).replace("\"id\":null,", ""), SUPERVISOR)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("id").asString();
        Map<String, Object> again = new LinkedHashMap<>(Map.of("id", "l1", "productId", a, "batchNo", "P1", "quantity", 2,
                "orderLineId", orderLine));
        savePz(pzBody(saved, List.of(again)), OPERATOR).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("Price required")));
        assertThat(jdbc.queryForObject("SELECT price FROM stock_document_lines WHERE document_id = ?::uuid",
                BigDecimal.class, saved)).isEqualByComparingTo("3.00");
    }

    @Test
    void supervisorTypedPriceIsKeptOnASplitLine() throws Exception {
        String a = product("RC-16");
        String order = sent(line(a, 10, "2.00"));
        String ol = orderLines(order).getFirst();
        String doc = received(order);
        List<Map<String, Object>> lines = List.of(
                new LinkedHashMap<>(Map.of("id", "l1", "productId", a, "batchNo", "S1", "quantity", 4, "price", "2.5000",
                        "orderLineId", ol)),
                new LinkedHashMap<>(Map.of("id", "x2", "productId", a, "batchNo", "S2", "quantity", 6, "price", "2.7500",
                        "orderLineId", ol)));
        postPz(pzBody(doc, lines), SUPERVISOR).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT unit_cost FROM batches WHERE seller_company_id = ? AND batch_no = 'S1'",
                BigDecimal.class, company)).isEqualByComparingTo("2.50");
        assertThat(jdbc.queryForObject("SELECT unit_cost FROM batches WHERE seller_company_id = ? AND batch_no = 'S2'",
                BigDecimal.class, company)).isEqualByComparingTo("2.75");
        assertThat(factSum(ol)).isEqualByComparingTo("26.50");
    }
}
