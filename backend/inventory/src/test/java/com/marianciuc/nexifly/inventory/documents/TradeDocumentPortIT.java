package com.marianciuc.nexifly.inventory.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.common.JsonText;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StockDocInput;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StockDocLineInput;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StockDocumentView;
import com.marianciuc.nexifly.inventory.documents.StockDocumentService.TradeLink;
import com.marianciuc.nexifly.inventory.location.LocationItBase;

import tools.jackson.databind.JsonNode;

/** A WZ / PZ linked to a trade order: link columns survive saves, the port is told about posting and storno. */
class TradeDocumentPortIT extends LocationItBase {

    /** Records the calls of {@link StockDocumentService}; may be told to veto a save. */
    static class RecordingPort implements TradeDocumentPort {
        final List<String> calls = new CopyOnWriteArrayList<>();
        final List<Integer> lineCounts = new CopyOnWriteArrayList<>();
        volatile boolean failBeforeSave;
        volatile boolean failOnReversed;

        @Override
        public void beforeSave(StockDocument doc, List<StockDocumentLine> lines) {
            calls.add("beforeSave");
            if (failBeforeSave) {
                throw new IllegalStateException("veto");
            }
        }

        @Override
        public void onPosted(StockDocument doc, List<StockDocumentLine> lines) {
            calls.add("onPosted:" + doc.getStatus());
            lineCounts.add(lines.size());
        }

        @Override
        public void onReversed(StockDocument doc, List<StockDocumentLine> lines) {
            calls.add("onReversed:" + doc.getStatus());
            if (failOnReversed) {
                throw new IllegalStateException("veto reversal");
            }
        }

        long count(String prefix) {
            return calls.stream().filter(c -> c.startsWith(prefix)).count();
        }
    }

    @TestConfiguration
    static class PortConfig {
        @Bean
        RecordingPort recordingPort() {
            return new RecordingPort();
        }
    }

    @Autowired
    StockDocumentService documents;
    @Autowired
    RecordingPort port;

    UUID product;
    UUID customer = UUID.randomUUID();
    UUID salesOrder = UUID.randomUUID();
    UUID orderLine = UUID.randomUUID();

    @BeforeEach
    void setUp() throws Exception {
        newCompany(false);
        counterparty(customer);
        salesOrder(salesOrder);
        product = product("TD-" + UUID.randomUUID().toString().substring(0, 6));
        receive(product, "B1", 100, null);
        orderLine(orderLine, 1);
        port.calls.clear();
        port.lineCounts.clear();
        port.failBeforeSave = false;
        port.failOnReversed = false;
        asSupervisor();
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    void counterparty(UUID id) {
        jdbc.update("""
                INSERT INTO counterparties (id, company_id, name, is_customer, is_supplier)
                VALUES (?, ?, 'Kontrahent testowy', true, true)""", id, company);
    }

    /** V26 gave sales_order_id its foreign key: the linked order must exist. */
    void salesOrder(UUID id) {
        jdbc.update("""
                INSERT INTO sales_orders (id, company_id, status, counterparty_id, warehouse_id, order_date,
                                          payment_term_days)
                VALUES (?, ?, 'CONFIRMED', ?, (SELECT id FROM warehouses WHERE owner_company_id = ? AND code = ?),
                        current_date, 14)""", id, company, customer, company, whCode);
    }

    /** V27 gave purchase_order_id its foreign key: the linked order must exist. */
    void purchaseOrder(UUID id) {
        jdbc.update("""
                INSERT INTO purchase_orders (id, company_id, status, counterparty_id, warehouse_id, order_date)
                VALUES (?, ?, 'SENT', ?, (SELECT id FROM warehouses WHERE owner_company_id = ? AND code = ?),
                        current_date)""", id, company, customer, company, whCode);
    }

    /** The sales listener checks the lines of a linked WZ against the order: the order lines must exist. */
    void orderLine(UUID id, int lineNo) {
        jdbc.update("""
                INSERT INTO sales_order_lines (id, order_id, line_no, product_id, unit_code, quantity, base_quantity,
                                               net_price, price_source, vat_rate, line_net, line_vat, line_gross)
                VALUES (?, ?, ?, ?, 'szt.', 1000, 1000, 1.0000, 'MANUAL', '23', 1000.00, 230.00, 1230.00)""", id,
                salesOrder, lineNo, product);
    }

    /** The purchase listener checks the lines of a linked PZ against the order: the order line must exist. */
    UUID purchaseOrderLine(UUID order) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO purchase_order_lines (id, order_id, line_no, product_id, unit_code, quantity, base_quantity,
                                                  net_price, vat_rate, line_net, line_vat, line_gross)
                VALUES (?, ?, 1, ?, 'szt.', 1000, 1000, 2.0000, '23', 2000.00, 460.00, 2460.00)""", id, order, product);
        return id;
    }

    void asSupervisor() {
        asRole("WAREHOUSE_SUPERVISOR");
    }

    void asRole(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new CurrentUser(UUID.randomUUID(), company, Set.of(role), Set.of()), null, List.of()));
    }

    StockDocInput pz(String id, int qty, String orderLineId) {
        StockDocLineInput line = new StockDocLineInput("l1", product.toString(), "", null, null, null, "B-PZ", null,
                qty, "2.00", null, null, orderLineId);
        return new StockDocInput(id, "PZ", whCode, null, "Dostawca", "FV 9", LocalDate.now(NexlifyTime.ZONE).toString(),
                null, null, null, List.of(line), List.of(), null, null, null);
    }

    int movementCount() {
        return jdbc.queryForObject("""
                SELECT count(*) FROM batch_movements m JOIN batches b ON b.id = m.batch_id WHERE b.offer_id = ?""",
                Integer.class, product);
    }

    List<UUID> movementCounterparties(String documentNo) {
        return jdbc.queryForList("""
                SELECT m.counterparty_id FROM batch_movements m JOIN batches b ON b.id = m.batch_id
                WHERE b.offer_id = ? AND m.document_no = ?""", UUID.class, product, documentNo);
    }

    StockDocInput wz(String id, int qty, String counterpartyId, String orderLineId) {
        StockDocLineInput line = new StockDocLineInput("l1", product.toString(), "", null, null, null, "B1", null, qty,
                "0", null, null, orderLineId);
        return new StockDocInput(id, "WZ", whCode, null, null, null, LocalDate.now(NexlifyTime.ZONE).toString(), null,
                null, null, List.of(line), List.of(), null, null, counterpartyId);
    }

    TradeLink link() {
        return new TradeLink(customer, salesOrder, null, "ZS/2026/12/0001");
    }

    Map<String, Object> columns(String id) {
        return jdbc.queryForMap("""
                SELECT counterparty_id, sales_order_id, purchase_order_id, trade_order_no, status
                FROM stock_documents WHERE id = ?::uuid""", id);
    }

    @Test
    void linkColumnsSurviveSaveAndPost() {
        StockDocumentView draft = documents.saveDraftLinked(wz(null, 5, null, orderLine.toString()), link());
        assertThat(columns(draft.id())).containsEntry("counterparty_id", customer)
                .containsEntry("sales_order_id", salesOrder).containsEntry("trade_order_no", "ZS/2026/12/0001");
        assertThat(draft.salesOrderId()).isEqualTo(salesOrder.toString());
        assertThat(draft.lines().getFirst().orderLineId()).isEqualTo(orderLine.toString());

        // re-saved through the public path with an input without any link (and with a foreign counterparty)
        StockDocumentView again = documents.saveDraft(wz(draft.id(), 6, UUID.randomUUID().toString(),
                orderLine.toString()));
        assertThat(again.counterpartyId()).isEqualTo(customer.toString());
        StockDocumentView posted = documents.post(wz(draft.id(), 6, null, orderLine.toString()));

        assertThat(posted.status()).isEqualTo("POSTED");
        Map<String, Object> cols = columns(draft.id());
        assertThat(cols).containsEntry("counterparty_id", customer).containsEntry("sales_order_id", salesOrder)
                .containsEntry("trade_order_no", "ZS/2026/12/0001").containsEntry("status", "POSTED");
        assertThat(cols.get("purchase_order_id")).isNull();
        assertThat(jdbc.queryForObject("SELECT order_line_id FROM stock_document_lines WHERE document_id = ?::uuid",
                UUID.class, draft.id())).isEqualTo(orderLine);
    }

    @Test
    void clientCannotSetOrderIds() throws Exception {
        UUID other = UUID.randomUUID();
        counterparty(other);
        UUID order = UUID.randomUUID();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "WZ");
        body.put("warehouseCode", whCode);
        body.put("date", LocalDate.now(NexlifyTime.ZONE).toString());
        body.put("lines", List.of());
        body.put("costs", List.of());
        body.put("salesOrderId", order.toString());
        body.put("purchaseOrderId", order.toString());
        body.put("tradeOrderNo", "ZS/X");
        body.put("counterpartyId", other.toString());
        JsonNode plain = call(owner(put("/api/v1/inventory/documents/drafts")).content(JsonText.write(body)),
                status().isOk());
        Map<String, Object> cols = columns(plain.get("id").asString());
        assertThat(cols.get("sales_order_id")).isNull();
        assertThat(cols.get("purchase_order_id")).isNull();
        assertThat(cols.get("trade_order_no")).isNull();
        assertThat(cols).containsEntry("counterparty_id", other); // a plain document stores the client's counterparty
        assertThat(plain.has("salesOrderId")).isFalse();
        assertThat(plain.get("counterpartyId").asString()).isEqualTo(other.toString());

        asSupervisor(); // the MockMvc call above cleared the security context of the test thread
        StockDocumentView linked = documents.saveDraftLinked(wz(null, 1, null, null), link());
        body.put("id", linked.id());
        call(owner(put("/api/v1/inventory/documents/drafts")).content(JsonText.write(body)), status().isOk());
        assertThat(columns(linked.id())).containsEntry("counterparty_id", customer)
                .containsEntry("sales_order_id", salesOrder).containsEntry("trade_order_no", "ZS/2026/12/0001");
        assertThat(columns(linked.id()).get("purchase_order_id")).isNull();

        asSupervisor();
        for (TradeLink bad : List.of(new TradeLink(customer, null, null, null),
                new TradeLink(customer, salesOrder, UUID.randomUUID(), null))) {
            assertThatThrownBy(() -> documents.saveDraftLinked(wz(null, 1, null, null), bad))
                    .isInstanceOf(com.marianciuc.nexifly.commons.error.ValidationException.class)
                    .hasMessageContaining("exactly one");
        }
    }

    @Test
    void portCalledOncePerPostAndOncePerStorno() {
        StockDocumentView doc = documents.saveDraftLinked(wz(null, 5, null, orderLine.toString()), link());
        assertThat(port.calls).containsExactly("beforeSave"); // the draft save
        port.calls.clear();
        documents.post(wz(doc.id(), 5, null, orderLine.toString()));
        assertThat(port.calls).containsExactly("beforeSave", "onPosted:POSTED");
        assertThat(port.lineCounts).containsExactly(1);

        port.calls.clear();
        documents.cancel(doc.id(), "pomyłka");
        assertThat(port.calls).containsExactly("onReversed:CANCELLED");

        port.calls.clear();
        StockDocumentView plain = documents.saveDraft(wz(null, 2, null, null));
        documents.post(wz(plain.id(), 2, null, null));
        documents.cancel(plain.id(), "x");
        assertThat(port.calls).isEmpty();

        StockDocumentView draftOnly = documents.saveDraftLinked(wz(null, 2, null, null), link());
        port.calls.clear();
        documents.cancel(draftOnly.id(), null); // a draft is dropped, nothing was posted
        assertThat(port.calls).isEmpty();
    }

    @Test
    void beforeSaveExceptionRollsBackThePost() {
        StockDocumentView doc = documents.saveDraftLinked(wz(null, 5, null, orderLine.toString()), link());
        int onHand = jdbc.queryForObject("SELECT on_hand FROM batches WHERE offer_id = ?", Integer.class, product);
        int movements = movementCount();
        port.failBeforeSave = true;
        assertThatThrownBy(() -> documents.post(wz(doc.id(), 5, null, orderLine.toString())))
                .hasMessageContaining("veto");
        assertThat(columns(doc.id())).containsEntry("status", "DRAFT");
        assertThat(jdbc.queryForObject("SELECT number FROM stock_documents WHERE id = ?::uuid", String.class, doc.id()))
                .isNull();
        assertThat(jdbc.queryForObject("SELECT on_hand FROM batches WHERE offer_id = ?", Integer.class, product))
                .isEqualTo(onHand);
        assertThat(movementCount()).isEqualTo(movements);
        assertThat(port.count("onPosted")).isZero();
    }

    @Test
    void movementCarriesCounterpartyId() {
        StockDocumentView doc = documents.saveDraftLinked(wz(null, 5, null, orderLine.toString()), link());
        StockDocumentView posted = documents.post(wz(doc.id(), 5, null, orderLine.toString()));
        List<UUID> ids = new ArrayList<>(movementCounterparties(posted.number()));
        assertThat(ids).isNotEmpty().allMatch(customer::equals);

        documents.cancel(doc.id(), "storno");
        ids = movementCounterparties(posted.number());
        assertThat(ids).hasSize(2).allMatch(customer::equals); // the WZ row and its storno row
        // movements of the plain PZ stay without a counterparty
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM batch_movements m JOIN batches b ON b.id = m.batch_id
                WHERE b.offer_id = ? AND m.document_type = 'PZ' AND m.counterparty_id IS NOT NULL""",
                Integer.class, product)).isZero();
    }

    @Test
    void plainDocumentIgnoresOrderLineId() {
        StockDocumentView draft = documents.saveDraft(wz(null, 3, null, orderLine.toString()));
        assertThat(draft.lines().getFirst().orderLineId()).isNull();
        documents.post(wz(draft.id(), 3, null, orderLine.toString()));
        assertThat(jdbc.queryForObject("SELECT order_line_id FROM stock_document_lines WHERE document_id = ?::uuid",
                UUID.class, draft.id())).isNull();
    }

    @Test
    void linkedLineResentWithoutOrderLineIdKeepsIt() {
        StockDocumentView draft = documents.saveDraftLinked(wz(null, 5, null, orderLine.toString()), link());
        StockDocumentView again = documents.saveDraft(wz(draft.id(), 6, null, null));
        assertThat(again.lines().getFirst().orderLineId()).isEqualTo(orderLine.toString());
        documents.post(wz(draft.id(), 6, null, null));
        assertThat(jdbc.queryForObject("SELECT order_line_id FROM stock_document_lines WHERE document_id = ?::uuid",
                UUID.class, draft.id())).isEqualTo(orderLine);

        // an explicit id wins
        UUID other = UUID.randomUUID();
        orderLine(other, 2);
        StockDocumentView second = documents.saveDraftLinked(wz(null, 1, null, orderLine.toString()), link());
        assertThat(documents.saveDraft(wz(second.id(), 1, null, other.toString())).lines().getFirst().orderLineId())
                .isEqualTo(other.toString());
    }

    @Test
    void costBlindResaveAndPostOfALinkedDraftKeepsLinkAndOrderLine() {
        StockDocumentView draft = documents.saveDraftLinked(wz(null, 5, null, orderLine.toString()), link());
        asRole("WAREHOUSE_OPERATOR");
        documents.saveDraft(wz(draft.id(), 4, UUID.randomUUID().toString(), null));
        StockDocumentView posted = documents.post(wz(draft.id(), 4, null, null));
        assertThat(posted.status()).isEqualTo("POSTED");
        assertThat(columns(draft.id())).containsEntry("counterparty_id", customer)
                .containsEntry("sales_order_id", salesOrder).containsEntry("trade_order_no", "ZS/2026/12/0001");
        assertThat(columns(draft.id()).get("purchase_order_id")).isNull();
        assertThat(jdbc.queryForObject("SELECT order_line_id FROM stock_document_lines WHERE document_id = ?::uuid",
                UUID.class, draft.id())).isEqualTo(orderLine);
    }

    @Test
    void newLineOnLinkedDraftTakesTheOnlyOrderLineOfItsProduct() {
        StockDocumentView draft = documents.saveDraftLinked(wz(null, 5, null, orderLine.toString()), link());
        StockDocLineInput kept = new StockDocLineInput("l1", product.toString(), "", null, null, null, "B1", null, 2,
                "0", null, null, null);
        StockDocLineInput added = new StockDocLineInput("l2", product.toString(), "", null, null, null, "B1", null, 1,
                "0", null, null, null);
        StockDocInput in = new StockDocInput(draft.id(), "WZ", whCode, null, null, null,
                LocalDate.now(NexlifyTime.ZONE).toString(), null, null, null, List.of(kept, added), List.of(), null,
                null, null);
        StockDocumentView saved = documents.saveDraft(in);
        assertThat(saved.lines().get(0).orderLineId()).isEqualTo(orderLine.toString());
        // a new line carries no id of its own; the sales listener gives it the only line of its product in the order
        assertThat(saved.lines().get(1).orderLineId()).isEqualTo(orderLine.toString());
    }

    @Test
    void linkedPzCarriesCounterpartyAndCallsPort() {
        UUID purchase = UUID.randomUUID();
        purchaseOrder(purchase);
        UUID purchaseLine = purchaseOrderLine(purchase);
        TradeLink buy = new TradeLink(customer, null, purchase, "ZZ/2026/12/0001");
        StockDocumentView draft = documents.saveDraftLinked(pz(null, 7, purchaseLine.toString()), buy);
        port.calls.clear();
        StockDocumentView posted = documents.post(pz(draft.id(), 7, purchaseLine.toString()));
        assertThat(port.calls).containsExactly("beforeSave", "onPosted:POSTED");
        assertThat(columns(draft.id())).containsEntry("purchase_order_id", purchase).containsEntry("counterparty_id",
                customer);
        assertThat(columns(draft.id()).get("sales_order_id")).isNull();
        assertThat(movementCounterparties(posted.number())).isNotEmpty().allMatch(customer::equals);
    }

    @Test
    void onReversedExceptionRollsBackTheStorno() {
        StockDocumentView draft = documents.saveDraftLinked(wz(null, 5, null, orderLine.toString()), link());
        documents.post(wz(draft.id(), 5, null, orderLine.toString()));
        int onHand = jdbc.queryForObject("SELECT on_hand FROM batches WHERE offer_id = ?", Integer.class, product);
        int movements = movementCount();
        port.failOnReversed = true;
        assertThatThrownBy(() -> documents.cancel(draft.id(), "x")).hasMessageContaining("veto reversal");
        assertThat(columns(draft.id())).containsEntry("status", "POSTED");
        assertThat(jdbc.queryForObject("SELECT on_hand FROM batches WHERE offer_id = ?", Integer.class, product))
                .isEqualTo(onHand);
        assertThat(movementCount()).isEqualTo(movements);
    }
}
