package com.marianciuc.nexifly.inventory.trade.sales;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.springframework.test.web.servlet.ResultActions;

import tools.jackson.databind.JsonNode;

/** Builders for the issue / document tests: stock by batch number, issue, post and storno of a WZ over the API. */
abstract class SalesIssueItBase extends SalesOrderItBase {

    static final String SUPERVISOR = "WAREHOUSE_SUPERVISOR";
    static final String OPERATOR = "WAREHOUSE_OPERATOR";
    static final String DOCS = "/api/v1/inventory/documents";

    /** A batch with a number the test knows; returns the number. */
    String batch(String product, int qty, String batchNo, Integer expiresInDays, String unitCost) {
        jdbc.update("""
                INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, received_at, received,
                                     on_hand, unit_cost, expires_at, status)
                VALUES (?, ?, ?::uuid, ?::uuid, ?, now(), ?, ?, ?::numeric, ?, 'ACTIVE')""", UUID.randomUUID(), company,
                product, wh, batchNo, qty, qty, unitCost,
                expiresInDays == null ? null : Date.valueOf(LocalDate.now(NexlifyTime.ZONE).plusDays(expiresInDays)));
        return batchNo;
    }

    /** A confirmed order (created and confirmed by a sales manager). */
    String confirmed(String... lines) throws Exception {
        String id = draft(lines);
        verb(id, "confirm").andExpect(status().isOk());
        return id;
    }

    ResultActions issue(String order, UUID forCompany, String roles) throws Exception {
        return mvc.perform(as(post(SO + "/" + order + "/issue"), forCompany, roles, ""));
    }

    /** Issues as a supervisor and returns the id of the WZ draft. */
    String issued(String order) throws Exception {
        String res = issue(order, company, SUPERVISOR).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString();
        return json.readTree(res).get("documentId").asString();
    }

    String orderStatus(String order) {
        return jdbc.queryForObject("SELECT status FROM sales_orders WHERE id = ?::uuid", String.class, order);
    }

    /** The order line ids in line order. */
    List<String> orderLines(String order) {
        return jdbc.queryForList("SELECT id::text FROM sales_order_lines WHERE order_id = ?::uuid ORDER BY line_no",
                String.class, order);
    }

    int issuedBase(String orderLine) {
        return jdbc.queryForObject("SELECT issued_base FROM sales_order_lines WHERE id = ?::uuid", Integer.class,
                orderLine);
    }

    /** Lines of a stored document: line_key, offer_id (product), batch_no, quantity, order_line_id. */
    List<Map<String, Object>> docLines(String doc) {
        return jdbc.queryForList("""
                SELECT line_key, offer_id::text AS product, batch_no, quantity, order_line_id::text AS order_line_id
                FROM stock_document_lines WHERE document_id = ?::uuid ORDER BY line_no""", doc);
    }

    /** The post body of a stored WZ draft with the given quantity per line (0 drops the line). */
    String wzBody(String doc, int... quantities) throws Exception {
        List<Map<String, Object>> stored = docLines(doc);
        List<Map<String, Object>> lines = new ArrayList<>();
        for (int i = 0; i < stored.size(); i++) {
            if (quantities[i] <= 0) {
                continue;
            }
            Map<String, Object> l = new LinkedHashMap<>();
            l.put("id", stored.get(i).get("line_key"));
            l.put("productId", stored.get(i).get("product"));
            l.put("batchNo", stored.get(i).get("batch_no"));
            l.put("quantity", quantities[i]);
            l.put("price", "0");
            lines.add(l);
        }
        return wzBody(doc, lines);
    }

    String wzBody(String doc, List<Map<String, Object>> lines) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", doc);
        body.put("type", "WZ");
        body.put("warehouseCode", jdbc.queryForObject("SELECT code FROM warehouses WHERE id = ?::uuid", String.class, wh));
        body.put("date", LocalDate.now(com.marianciuc.nexifly.commons.time.NexlifyTime.ZONE).toString());
        body.put("lines", lines);
        body.put("costs", List.of());
        return json.writeValueAsString(body);
    }

    ResultActions postWz(String body, String roles) throws Exception {
        return mvc.perform(as(post(DOCS), company, roles, "").content(body));
    }

    ResultActions saveWz(String body, String roles) throws Exception {
        return mvc.perform(as(put(DOCS + "/drafts"), company, roles, "").content(body));
    }

    /** Posts the draft with the given quantities as a supervisor and expects 200. */
    void postDraft(String doc, int... quantities) throws Exception {
        postWz(wzBody(doc, quantities), SUPERVISOR).andExpect(status().isOk());
    }

    ResultActions storno(String doc, String roles) throws Exception {
        return mvc.perform(as(post(DOCS + "/" + doc + "/cancel"), company, roles, ""));
    }

    String docStatus(String doc) {
        return jdbc.queryForObject("SELECT status FROM stock_documents WHERE id = ?::uuid", String.class, doc);
    }

    JsonNode tree(String raw) throws Exception {
        return json.readTree(raw);
    }

    /** Payloads of the events of a document, oldest first. */
    List<JsonNode> events(String type, String doc) throws Exception {
        List<String> raw = jdbc.queryForList("""
                SELECT payload::text FROM outbox_events WHERE event_type = ? AND aggregate_id = ?::uuid ORDER BY seq""",
                String.class, type, doc);
        List<JsonNode> out = new ArrayList<>();
        for (String r : raw) {
            out.add(json.readTree(r).get("payload"));
        }
        return out;
    }
}
