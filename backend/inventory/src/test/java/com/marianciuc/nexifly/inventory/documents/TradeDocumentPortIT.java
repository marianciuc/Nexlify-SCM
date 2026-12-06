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
        product = product("TD-" + UUID.randomUUID().toString().substring(0, 6));
        receive(product, "B1", 100, null);
        port.calls.clear();
        port.lineCounts.clear();
        port.failBeforeSave = false;
        asSupervisor();
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    void asSupervisor() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new CurrentUser(UUID.randomUUID(), company, Set.of("WAREHOUSE_SUPERVISOR"), Set.of()), null, List.of()));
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
        assertThatThrownBy(() -> documents.saveDraftLinked(wz(null, 1, null, null),
                new TradeLink(customer, null, null, null))).isInstanceOf(RuntimeException.class);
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
        int movements = jdbc.queryForObject("SELECT count(*) FROM batch_movements", Integer.class);
        port.failBeforeSave = true;
        assertThatThrownBy(() -> documents.post(wz(doc.id(), 5, null, orderLine.toString())))
                .hasMessageContaining("veto");
        assertThat(columns(doc.id())).containsEntry("status", "DRAFT");
        assertThat(jdbc.queryForObject("SELECT number FROM stock_documents WHERE id = ?::uuid", String.class, doc.id()))
                .isNull();
        assertThat(jdbc.queryForObject("SELECT on_hand FROM batches WHERE offer_id = ?", Integer.class, product))
                .isEqualTo(onHand);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM batch_movements", Integer.class)).isEqualTo(movements);
        assertThat(port.count("onPosted")).isZero();
    }

    @Test
    void movementCarriesCounterpartyId() {
        StockDocumentView doc = documents.saveDraftLinked(wz(null, 5, null, orderLine.toString()), link());
        StockDocumentView posted = documents.post(wz(doc.id(), 5, null, orderLine.toString()));
        List<UUID> ids = new ArrayList<>(jdbc.queryForList(
                "SELECT counterparty_id FROM batch_movements WHERE document_no = ? AND document_type = 'WZ'",
                UUID.class, posted.number()));
        assertThat(ids).isNotEmpty().allMatch(customer::equals);

        documents.cancel(doc.id(), "storno");
        ids = jdbc.queryForList("SELECT counterparty_id FROM batch_movements WHERE document_no = ?", UUID.class,
                posted.number());
        assertThat(ids).hasSize(2).allMatch(customer::equals); // the WZ row and its storno row
        // movements of the plain PZ stay without a counterparty
        assertThat(jdbc.queryForObject("SELECT count(*) FROM batch_movements WHERE document_type = 'PZ' "
                + "AND counterparty_id IS NOT NULL", Integer.class)).isZero();
    }
}
