package com.marianciuc.nexifly.inventory.trade.purchase;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.test.web.servlet.ResultActions;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.common.TradePriceVisibility;

import tools.jackson.databind.JsonNode;

/** Builders of the receive tests: send, receive, PZ draft / post / storno over the API, and the stored facts. */
abstract class PurchaseReceiveItBase extends PurchaseOrderItBase {

    static final String SUPERVISOR = "WAREHOUSE_SUPERVISOR";
    static final String OPERATOR = "WAREHOUSE_OPERATOR";
    static final String DOCS = "/api/v1/inventory/documents";
    static final Set<String> FORBIDDEN_EXTRA = Set.of("price", "value", "unitCost", "marginPct", "belowCost");

    /** A sent order. */
    String sent(String... lines) throws Exception {
        String id = draft(lines);
        verb(id, "send").andReturn();
        return id;
    }

    ResultActions receive(String order, UUID forCompany, String roles) throws Exception {
        return mvc.perform(as(post(PO + "/" + order + "/receive"), forCompany, roles, ""));
    }

    /** Receives as a supervisor and returns the id of the PZ draft. */
    String received(String order) throws Exception {
        String res = receive(order, company, SUPERVISOR).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString();
        return json.readTree(res).get("documentId").asString();
    }

    String orderStatus(String order) {
        return jdbc.queryForObject("SELECT status FROM purchase_orders WHERE id = ?::uuid", String.class, order);
    }

    List<String> orderLines(String order) {
        return jdbc.queryForList("SELECT id::text FROM purchase_order_lines WHERE order_id = ?::uuid ORDER BY line_no",
                String.class, order);
    }

    int receivedBase(String orderLine) {
        return jdbc.queryForObject("SELECT received_base FROM purchase_order_lines WHERE id = ?::uuid", Integer.class,
                orderLine);
    }

    /** Lines of a stored document: key, product (of the order line), unit, quantity, price, order line. */
    List<Map<String, Object>> docLines(String doc) {
        return jdbc.queryForList("""
                SELECT l.line_key, pl.product_id::text AS product, l.unit, l.batch_no, l.quantity, l.price,
                       l.order_line_id::text AS order_line_id
                FROM stock_document_lines l LEFT JOIN purchase_order_lines pl ON pl.id = l.order_line_id
                WHERE l.document_id = ?::uuid ORDER BY l.line_no""", doc);
    }

    /** The post body of a stored PZ draft: batch {@code B<n>} and the given quantity per line (0 drops the line). */
    String pzBody(String doc, String batchPrefix, boolean sendPrice, int... quantities) throws Exception {
        List<Map<String, Object>> stored = docLines(doc);
        List<Map<String, Object>> lines = new ArrayList<>();
        for (int i = 0; i < stored.size(); i++) {
            if (quantities[i] <= 0) {
                continue;
            }
            Map<String, Object> l = new LinkedHashMap<>();
            l.put("id", stored.get(i).get("line_key"));
            l.put("productId", stored.get(i).get("product"));
            l.put("unit", "szt.".equals(stored.get(i).get("unit")) ? null : stored.get(i).get("unit"));
            l.put("batchNo", batchPrefix + (i + 1));
            l.put("quantity", quantities[i]);
            if (sendPrice) {
                l.put("price", stored.get(i).get("price").toString());
            }
            lines.add(l);
        }
        return pzBody(doc, lines);
    }

    String pzBody(String doc, List<Map<String, Object>> lines) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", doc);
        body.put("type", "PZ");
        body.put("warehouseCode", jdbc.queryForObject("SELECT code FROM warehouses WHERE id = ?::uuid", String.class, wh));
        body.put("date", LocalDate.now(NexlifyTime.ZONE).toString());
        body.put("lines", lines);
        body.put("costs", List.of());
        return json.writeValueAsString(body);
    }

    ResultActions postPz(String body, String roles) throws Exception {
        return mvc.perform(as(post(DOCS), company, roles, "").content(body));
    }

    ResultActions savePz(String body, String roles) throws Exception {
        return mvc.perform(as(put(DOCS + "/drafts"), company, roles, "").content(body));
    }

    /** Posts the draft as a supervisor with these quantities (batch B1, B2 ...) and expects 200. */
    void postAll(String doc, String batchPrefix, int... quantities) throws Exception {
        postPz(pzBody(doc, batchPrefix, true, quantities), SUPERVISOR).andExpect(status().isOk());
    }

    ResultActions storno(String doc, String roles) throws Exception {
        return mvc.perform(as(post(DOCS + "/" + doc + "/cancel"), company, roles, ""));
    }

    String docStatus(String doc) {
        return jdbc.queryForObject("SELECT status FROM stock_documents WHERE id = ?::uuid", String.class, doc);
    }

    int onHandOf(String batchNo) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(on_hand), 0) FROM batches WHERE seller_company_id = ? AND batch_no = ?",
                Integer.class, company, batchNo);
    }

    int batchCount() {
        return jdbc.queryForObject("SELECT count(*) FROM batches WHERE seller_company_id = ?", Integer.class, company);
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

    java.math.BigDecimal factSum(String orderLine) {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(amount_net), 0) FROM trade_line_facts WHERE order_line_id = ?::uuid
                AND kind = 'PURCHASE' AND reversed_at IS NULL""", java.math.BigDecimal.class, orderLine);
    }

    /** Every key of the tree (any depth) that an operator must not see. */
    static List<String> leaks(JsonNode node, String path) {
        List<String> out = new ArrayList<>();
        if (node.isObject()) {
            for (String key : node.propertyNames()) {
                if (TradePriceVisibility.TRADE_PRICE_KEYS.contains(key) || FORBIDDEN_EXTRA.contains(key)) {
                    out.add(path + "." + key);
                }
                out.addAll(leaks(node.get(key), path + "." + key));
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                out.addAll(leaks(node.get(i), path + "[" + i + "]"));
            }
        }
        return out;
    }

    JsonNode read(String url, String roles) throws Exception {
        return tree(mvc.perform(as(get(url), company, roles, "")).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
    }
}
