package com.marianciuc.nexifly.inventory.stock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.common.JsonText;
import com.marianciuc.nexifly.inventory.location.LocationItBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** One low-stock check on every path that changes availability: documents, stocktake, receipts. */
class LowStockMonitorIT extends LocationItBase {

    UUID product;

    @BeforeEach
    void stock() throws Exception {
        newCompany(false);
        product = product("LOW-1");
    }

    UUID level() {
        return jdbc.queryForObject("SELECT id FROM stock_levels WHERE offer_id = ? AND warehouse_id = ?", UUID.class,
                product, whId);
    }

    void bounds(int min, Integer max, Integer reorderQty) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("min", min);
        body.put("max", max);
        body.put("reorderQty", reorderQty);
        call(owner(put("/api/v1/inventory/stock-levels/{id}", level())).content(JsonText.write(body)),
                status().isNoContent());
    }

    String issue(String type, String batchNo, int qty) throws Exception {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("id", "l1");
        line.put("productId", product.toString());
        line.put("productName", "");
        line.put("batchNo", batchNo);
        line.put("quantity", qty);
        line.put("price", "0");
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("type", type);
        doc.put("warehouseCode", whCode);
        doc.put("date", LocalDate.now(NexlifyTime.ZONE).toString());
        doc.put("lines", List.of(line));
        doc.put("costs", List.of());
        if ("RW".equals(type)) {
            doc.put("reason", "DAMAGE");
        }
        return call(owner(post("/api/v1/inventory/documents")).content(JsonText.write(doc)), status().isOk())
                .get("id").asString();
    }

    List<JsonNode> lows() {
        return jdbc.queryForList("SELECT payload::text FROM outbox_events WHERE aggregate_id = ? "
                        + "AND event_type = 'StockLevelLow' ORDER BY seq", String.class, product).stream()
                .map(raw -> JsonText.mapper().readTree(raw)).map(n -> n.has("payload") ? n.path("payload") : n)
                .toList();
    }

    boolean notified() {
        return jdbc.queryForObject("SELECT low_notified FROM stock_levels WHERE id = ?", Boolean.class, level());
    }

    @Test
    void wzPostingBelowMinEmitsStockLevelLowOnce() throws Exception {
        receive(product, "B1", 12, null);
        bounds(10, 40, 25);
        issue("WZ", "B1", 5);
        assertThat(lows()).hasSize(1);
        JsonNode low = lows().getFirst();
        assertThat(low.path("available").asInt()).isEqualTo(7);
        assertThat(low.path("reorderPoint").asInt()).isEqualTo(10);
        assertThat(low.path("maxLevel").asInt()).isEqualTo(40);
        assertThat(low.path("reorderQty").asInt()).isEqualTo(25);
        assertThat(low.path("offerId").asString()).isEqualTo(product.toString());
        assertThat(low.path("productId").asString()).isEqualTo(product.toString());
        assertThat(low.path("sellerCompanyId").asString()).isEqualTo(company.toString());
        issue("WZ", "B1", 1);
        assertThat(lows()).hasSize(1);
    }

    @Test
    void optionalBoundsAreAbsentWhenNotSet() throws Exception {
        receive(product, "B1", 12, null);
        bounds(10, null, null);
        issue("WZ", "B1", 5);
        JsonNode low = lows().getFirst();
        assertThat(low.has("maxLevel")).isFalse();
        assertThat(low.has("reorderQty")).isFalse();
    }

    @Test
    void rwPostingBelowMinEmits() throws Exception {
        receive(product, "B1", 12, null);
        bounds(10, null, null);
        issue("RW", "B1", 5);
        assertThat(lows()).hasSize(1);
    }

    @Test
    void stocktakeShortageBelowMinEmits() throws Exception {
        receive(product, "B1", 12, null);
        bounds(10, null, null);
        JsonNode sheet = call(owner(post("/api/v1/inventory/stocktakes")).content(
                "{\"warehouseCode\":\"%s\",\"zoneId\":null,\"blind\":true,\"counterName\":\"Ewa\"}".formatted(whCode)),
                status().isOk());
        String id = sheet.get("id").asString();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (JsonNode l : sheet.get("lines")) {
            counts.put(l.get("id").asString(), 4);
        }
        call(owner(put("/api/v1/inventory/stocktakes/{id}/counts", id)).content(JsonText.write(Map.of("counts", counts))),
                status().isOk());
        call(owner(post("/api/v1/inventory/stocktakes/{id}/post", id)), status().isOk());
        assertThat(lows()).hasSize(1);
        assertThat(lows().getFirst().path("available").asInt()).isEqualTo(4);
    }

    @Test
    void receiptAboveMinResetsFlag() throws Exception {
        receive(product, "B1", 12, null);
        bounds(10, null, null);
        issue("WZ", "B1", 5);
        assertThat(notified()).isTrue();
        receive(product, "B2", 20, null);
        assertThat(notified()).isFalse();
        issue("WZ", "B2", 19);
        assertThat(lows()).hasSize(2);
    }

    @Test
    void productWithoutOfferEmitsWithSku() throws Exception {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM offers WHERE id = ?", Integer.class, product)).isZero();
        receive(product, "B1", 12, null);
        bounds(10, null, null);
        issue("WZ", "B1", 5);
        assertThat(lows().getFirst().path("sku").asString()).isEqualTo("LOW-1");
        assertThat(lows().getFirst().path("sellerCompanyId").asString()).isEqualTo(company.toString());
    }

    @Test
    void levelWithoutMinimumNeverEmits() throws Exception {
        receive(product, "B1", 12, null);
        issue("WZ", "B1", 11);
        assertThat(lows()).isEmpty();
    }

    @Test
    void blockingABatchBelowMinEmitsOnce() throws Exception {
        UUID b = receive(product, "B1", 12, null);
        bounds(10, null, null);
        call(owner(post("/api/v1/inventory/batches/{id}/block", b)).content("{\"quantity\":5,\"reason\":\"QC\"}"),
                status().is2xxSuccessful());
        assertThat(lows()).hasSize(1);
        assertThat(lows().getFirst().path("available").asInt()).isEqualTo(7);
        call(owner(post("/api/v1/inventory/batches/{id}/block", b)).content("{\"quantity\":6,\"reason\":\"QC\"}"),
                status().is2xxSuccessful());
        assertThat(lows()).hasSize(1);
    }

    @Test
    void recallBelowMinEmits() throws Exception {
        UUID b = receive(product, "B1", 12, null);
        bounds(10, null, null);
        call(owner(post("/api/v1/inventory/batches/{id}/recall", b)).content("{\"reason\":\"jakosc\"}"),
                status().is2xxSuccessful());
        assertThat(lows()).hasSize(1);
        assertThat(lows().getFirst().path("available").asInt()).isZero();
    }

    @Test
    void reversingAPzBelowMinEmits() throws Exception {
        receive(product, "B1", 12, null);
        String pz = jdbc.queryForObject("SELECT id::text FROM stock_documents WHERE owner_company_id = ? AND type = 'PZ'",
                String.class, company);
        bounds(10, null, null);
        call(owner(post("/api/v1/inventory/documents/{id}/cancel", pz)).content("{\"reason\":\"blad\"}"),
                status().is2xxSuccessful());
        assertThat(lows()).hasSize(1);
        assertThat(lows().getFirst().path("available").asInt()).isZero();
    }

    @Test
    void reversingAWzAboveMinResetsFlag() throws Exception {
        receive(product, "B1", 12, null);
        bounds(10, null, null);
        String wz = issue("WZ", "B1", 5);
        assertThat(notified()).isTrue();
        call(owner(post("/api/v1/inventory/documents/{id}/cancel", wz)).content("{\"reason\":\"blad\"}"),
                status().is2xxSuccessful());
        assertThat(notified()).isFalse();
        issue("WZ", "B1", 5);
        assertThat(lows()).hasSize(2);
    }

    @Test
    void raisingTheMinimumAboveStockEmitsImmediately() throws Exception {
        receive(product, "B1", 12, null);
        bounds(20, null, null);
        assertThat(lows()).hasSize(1);
        bounds(20, null, null);
        assertThat(lows()).hasSize(1);
    }

    @Test
    void stocktakeShortageAndSurplusInOnePairEndingAboveMinEmitsNothing() throws Exception {
        receive(product, "B1", 12, null);
        receive(product, "B2", 3, null);
        bounds(14, null, null);
        JsonNode sheet = call(owner(post("/api/v1/inventory/stocktakes")).content(
                "{\"warehouseCode\":\"%s\",\"zoneId\":null,\"blind\":true,\"counterName\":\"Ewa\"}".formatted(whCode)),
                status().isOk());
        String id = sheet.get("id").asString();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (JsonNode l : sheet.get("lines")) {
            counts.put(l.get("id").asString(), "B1".equals(l.get("batchNo").asString()) ? 9 : 6);
        }
        call(owner(put("/api/v1/inventory/stocktakes/{id}/counts", id)).content(JsonText.write(Map.of("counts", counts))),
                status().isOk());
        call(owner(post("/api/v1/inventory/stocktakes/{id}/post", id)), status().isOk());
        assertThat(lows()).isEmpty();
        assertThat(notified()).isFalse();
    }

    @Test
    void minimumSetToZeroAndBackEmitsAgain() throws Exception {
        receive(product, "B1", 5, null);
        bounds(10, null, null);
        assertThat(lows()).hasSize(1);
        assertThat(notified()).isTrue();
        bounds(0, null, null);
        assertThat(notified()).isFalse();
        bounds(10, null, null);
        assertThat(lows()).hasSize(2);
    }

    @Test
    void cancellingATransferResetsTheFlag() throws Exception {
        plan(company, true);
        String other = "T" + company.toString().substring(0, 6).toUpperCase();
        warehouse(company, other);
        receive(product, "B1", 12, null);
        bounds(10, null, null);
        JsonNode t = call(owner(post("/api/v1/inventory/transfers")).content(
                "{\"from\":\"%s\",\"to\":\"%s\",\"productName\":\"Produkt LOW-1\",\"quantity\":5,\"neededBy\":\"%s\",\"offerId\":\"%s\"}"
                        .formatted(whCode, other, LocalDate.now(NexlifyTime.ZONE).plusDays(7), product)),
                status().is2xxSuccessful());
        assertThat(lows()).hasSize(1);
        call(owner(post("/api/v1/inventory/transfers/{id}/cancel", t.get("id").asString())), status().is2xxSuccessful());
        assertThat(notified()).isFalse();
    }
}
