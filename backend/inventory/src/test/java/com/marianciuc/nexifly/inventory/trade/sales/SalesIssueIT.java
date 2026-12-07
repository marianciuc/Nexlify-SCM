package com.marianciuc.nexifly.inventory.trade.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("integration")
class SalesIssueIT extends SalesIssueItBase {

    long onHand() {
        return jdbc.queryForObject("SELECT COALESCE(SUM(on_hand), 0) FROM batches WHERE seller_company_id = ?",
                Long.class, company);
    }

    long reserved() {
        return jdbc.queryForObject("SELECT COALESCE(SUM(reserved), 0) FROM batches WHERE seller_company_id = ?",
                Long.class, company);
    }

    @Test
    void issueCreatesOneDraftWithBatchLinesFefo() throws Exception {
        String p = product("IS-1", "10.0");
        batch(p, 5, "LATE", 60, "1.00");
        batch(p, 5, "EARLY", 10, "1.00");
        String order = confirmed(line(p, 8));
        String orderLine = orderLines(order).getFirst();

        String doc = issued(order);

        Map<String, Object> d = jdbc.queryForMap("""
                SELECT type, status, sales_order_id::text AS so, counterparty_id::text AS cp, trade_order_no,
                       counterparty AS cp_text
                FROM stock_documents WHERE id = ?::uuid""", doc);
        assertThat(d).containsEntry("type", "WZ").containsEntry("status", "DRAFT").containsEntry("so", order)
                .containsEntry("cp", cp).containsEntry("cp_text", "Klient");
        assertThat(d.get("trade_order_no")).isNotNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_documents WHERE sales_order_id = ?::uuid",
                Integer.class, order)).isEqualTo(1);
        List<Map<String, Object>> lines = docLines(doc);
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).containsEntry("batch_no", "EARLY").containsEntry("quantity", 5)
                .containsEntry("order_line_id", orderLine).containsEntry("product", p);
        assertThat(lines.get(1)).containsEntry("batch_no", "LATE").containsEntry("quantity", 3)
                .containsEntry("order_line_id", orderLine);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM stock_document_lines WHERE document_id = ?::uuid AND product_name = ''""",
                Integer.class, doc)).as("a draft made from an order names its products").isZero();
        assertThat(orderStatus(order)).isEqualTo("CONFIRMED"); // a draft issues nothing
    }

    @Test
    void resavingTheDraftWithANoteKeepsTheCounterpartyText() throws Exception {
        String p = product("IS-1B", "10.0");
        batch(p, 5, "B1", 10, "1.00");
        String order = confirmed(line(p, 4));
        String doc = issued(order);

        Map<String, Object> body = json.readValue(wzBody(doc, 4), new tools.jackson.core.type.TypeReference<>() {
        });
        body.put("note", "Odbiór osobisty");
        saveWz(json.writeValueAsString(body), SUPERVISOR).andExpect(status().isOk());

        Map<String, Object> d = jdbc.queryForMap(
                "SELECT counterparty, note FROM stock_documents WHERE id = ?::uuid", doc);
        assertThat(d).containsEntry("counterparty", "Klient").containsEntry("note", "Odbiór osobisty");
    }

    @Test
    void issueSplitsAcrossBatchesWithEachLineKeepingItsOrderLineId() throws Exception {
        String p = product("IS-2", "10.0");
        batch(p, 7, "B1", 10, "1.00");
        batch(p, 5, "B2", 40, "1.00");
        String order = confirmed(line(p, 4), line(p, 6));
        List<String> ol = orderLines(order);

        List<Map<String, Object>> lines = docLines(issued(order));

        assertThat(lines).extracting(l -> l.get("order_line_id") + "/" + l.get("batch_no") + "/" + l.get("quantity"))
                .containsExactly(ol.get(0) + "/B1/4", ol.get(1) + "/B1/3", ol.get(1) + "/B2/3");
    }

    @Test
    void shortStockIssuesWhatExistsAndSkipsTheRest() throws Exception {
        String p = product("IS-3", "10.0");
        String none = product("IS-3B", "10.0");
        batch(p, 4, "B1", null, "1.00");
        String order = confirmed(line(p, 10), line(none, 2));

        List<Map<String, Object>> lines = docLines(issued(order));

        assertThat(lines).hasSize(1);
        assertThat(lines.getFirst()).containsEntry("product", p).containsEntry("quantity", 4);
    }

    @Test
    void recalledBlockedAndExpiredStockIsNotIssued() throws Exception {
        String p = product("IS-3C", "10.0");
        batch(p, 5, "OLD", -1, "1.00");
        batch(p, 5, "REC", null, "1.00");
        jdbc.update("UPDATE batches SET recalled_at = now(), status = 'RECALLED' WHERE batch_no = 'REC' AND seller_company_id = ?",
                company);
        batch(p, 5, "OK", null, "1.00");
        jdbc.update("UPDATE batches SET blocked = 2 WHERE batch_no = 'OK' AND seller_company_id = ?", company);
        String order = confirmed(line(p, 10));

        List<Map<String, Object>> lines = docLines(issued(order));

        assertThat(lines).hasSize(1);
        assertThat(lines.getFirst()).containsEntry("batch_no", "OK").containsEntry("quantity", 3);
    }

    @Test
    void nothingOnHandIs409() throws Exception {
        String p = product("IS-4", "10.0");
        String order = confirmed(line(p, 3));
        issue(order, company, SUPERVISOR).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SALES_ORDER_NOTHING_TO_ISSUE"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_documents WHERE sales_order_id = ?::uuid",
                Integer.class, order)).isZero();
    }

    @Test
    void secondIssueWhileDraftOpenIs409() throws Exception {
        String p = product("IS-5", "10.0");
        batch(p, 10, "B1", null, "1.00");
        String order = confirmed(line(p, 5));
        issued(order);
        issue(order, company, SUPERVISOR).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SALES_ORDER_OPEN_DOCUMENT"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_documents WHERE sales_order_id = ?::uuid",
                Integer.class, order)).isEqualTo(1);
    }

    @Test
    void afterPartialPostNextIssueTakesTheRemainderOnly() throws Exception {
        String p = product("IS-6", "10.0");
        batch(p, 10, "B1", null, "1.00");
        String order = confirmed(line(p, 10));
        String first = issued(order);
        postDraft(first, 6);
        assertThat(orderStatus(order)).isEqualTo("PARTIALLY_ISSUED");

        List<Map<String, Object>> lines = docLines(issued(order));

        assertThat(lines).hasSize(1);
        assertThat(lines.getFirst()).containsEntry("quantity", 4).containsEntry("batch_no", "B1");
    }

    @Test
    void issueDoesNotChangeBatchesReserved() throws Exception {
        String p = product("IS-7", "10.0");
        batch(p, 10, "B1", null, "1.00");
        String order = confirmed(line(p, 5));
        long reservedBefore = reserved();
        long onHandBefore = onHand();
        issued(order);
        assertThat(reserved()).isEqualTo(reservedBefore).isZero();
        assertThat(onHand()).isEqualTo(onHandBefore);
    }

    @Test
    void foreignOrderIs404() throws Exception {
        String p = product("IS-8", "10.0");
        batch(p, 10, "B1", null, "1.00");
        String order = confirmed(line(p, 5));
        issue(order, UUID.randomUUID(), SUPERVISOR).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SALES_ORDER_NOT_FOUND"));
        issue("not-a-uuid", company, SUPERVISOR).andExpect(status().isNotFound());
    }

    @Test
    void salesManagerWithoutDocRoleIs403() throws Exception {
        String p = product("IS-9", "10.0");
        batch(p, 10, "B1", null, "1.00");
        String order = confirmed(line(p, 5));
        issue(order, company, SALES).andExpect(status().isForbidden());
    }

    @Test
    void onlyAConfirmedOrderCanBeIssued() throws Exception {
        String p = product("IS-10", "10.0");
        batch(p, 10, "B1", null, "1.00");
        String draft = draft(line(p, 5));
        issue(draft, company, SUPERVISOR).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SALES_ORDER_INVALID_TRANSITION"));
        String cancelled = confirmed(line(p, 5));
        verb(cancelled, "cancel").andExpect(status().isOk());
        issue(cancelled, company, SUPERVISOR).andExpect(status().isConflict());
    }

    @Test
    void archivedCustomerCannotBeIssued() throws Exception {
        String p = product("IS-11", "10.0");
        batch(p, 10, "B1", null, "1.00");
        String order = confirmed(line(p, 5));
        jdbc.update("UPDATE counterparties SET status = 'ARCHIVED' WHERE id = ?::uuid", cp);
        issue(order, company, SUPERVISOR).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("COUNTERPARTY_ARCHIVED"));
    }
}
