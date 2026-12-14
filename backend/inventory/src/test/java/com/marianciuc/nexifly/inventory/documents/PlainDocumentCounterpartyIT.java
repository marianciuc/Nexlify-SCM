package com.marianciuc.nexifly.inventory.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.common.JsonText;
import com.marianciuc.nexifly.inventory.location.LocationItBase;

import tools.jackson.databind.JsonNode;

/** A counterparty chosen on a plain PZ / WZ: validated, printed, and carried into the product movements. */
class PlainDocumentCounterpartyIT extends LocationItBase {

    UUID product;

    @BeforeEach
    void setUp() throws Exception {
        newCompany(false);
        product = product("CP-" + UUID.randomUUID().toString().substring(0, 6));
        receive(product, "B1", 50, null);
    }

    UUID counterparty(String name) throws Exception {
        JsonNode c = call(owner(post("/api/v1/inventory/counterparties"))
                .content("{\"name\":\"%s\",\"isCustomer\":true,\"isSupplier\":true}".formatted(name)),
                status().isCreated());
        return UUID.fromString(c.get("id").asString());
    }

    Map<String, Object> doc(String type, String counterpartyId, int qty) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("id", "l1");
        line.put("productId", product.toString());
        line.put("productName", "");
        line.put("batchNo", "WZ".equals(type) ? "B1" : "B2");
        line.put("quantity", qty);
        line.put("price", "3.00");
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("type", type);
        d.put("warehouseCode", whCode);
        d.put("date", LocalDate.now(NexlifyTime.ZONE).toString());
        d.put("lines", List.of(line));
        d.put("costs", List.of());
        d.put("note", "uwaga magazyniera");
        if ("PZ".equals(type)) {
            d.put("supplierName", "Wpisany ręcznie");
            d.put("supplierDocNo", "FV 7");
        }
        if (counterpartyId != null) {
            d.put("counterpartyId", counterpartyId);
        }
        return d;
    }

    JsonNode post(Map<String, Object> d, org.springframework.test.web.servlet.ResultMatcher expected) throws Exception {
        return call(owner(post("/api/v1/inventory/documents")).content(JsonText.write(d)), expected);
    }

    JsonNode draft(Map<String, Object> d, org.springframework.test.web.servlet.ResultMatcher expected)
            throws Exception {
        return call(owner(put("/api/v1/inventory/documents/drafts")).content(JsonText.write(d)), expected);
    }

    @Test
    void plainWzWithCounterpartyStoresTextAndMovementBuyer() throws Exception {
        UUID cp = counterparty("Hurtownia Kowalski");
        JsonNode posted = post(doc("WZ", cp.toString(), 5), status().isOk());
        assertThat(posted.get("counterpartyId").asString()).isEqualTo(cp.toString());
        assertThat(posted.get("counterparty").asString()).isEqualTo("Hurtownia Kowalski");
        assertThat(posted.get("note").asString()).isEqualTo("uwaga magazyniera");
        Map<String, Object> m = jdbc.queryForMap("""
                SELECT m.counterparty_id, m.buyer_name FROM batch_movements m JOIN batches b ON b.id = m.batch_id
                WHERE b.offer_id = ? AND m.document_type = 'WZ'""", product);
        assertThat(m).containsEntry("counterparty_id", cp).containsEntry("buyer_name", "Hurtownia Kowalski");
    }

    @Test
    void plainPzWithCounterpartyTakesItsNameAsSupplier() throws Exception {
        UUID cp = counterparty("Dostawca Nowak");
        JsonNode posted = post(doc("PZ", cp.toString(), 4), status().isOk());
        assertThat(posted.get("supplierName").asString()).isEqualTo("Dostawca Nowak");
        assertThat(posted.get("counterparty").asString()).isEqualTo("Dostawca Nowak · FV 7");
        assertThat(jdbc.queryForObject("""
                SELECT m.counterparty_id FROM batch_movements m JOIN batches b ON b.id = m.batch_id
                WHERE b.offer_id = ? AND b.batch_no = 'B2'""", UUID.class, product)).isEqualTo(cp);
    }

    @Test
    void unknownForeignAndMalformedCounterpartyIs404() throws Exception {
        UUID foreignCompany = UUID.randomUUID();
        JsonNode foreign = call(of(foreignCompany, post("/api/v1/inventory/counterparties"))
                .content("{\"name\":\"Obcy\",\"isCustomer\":true}"), status().isCreated());
        for (String bad : List.of(UUID.randomUUID().toString(), foreign.get("id").asString(), "not-a-uuid")) {
            for (String type : List.of("WZ", "PZ")) {
                JsonNode err = post(doc(type, bad, 1), status().isNotFound());
                assertThat(err.get("code").asString()).isEqualTo("COUNTERPARTY_NOT_FOUND");
                draft(doc(type, bad, 1), status().isNotFound());
            }
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_documents WHERE owner_company_id = ? AND type = 'WZ'",
                Integer.class, company)).isZero();
    }

    @Test
    void archivedCounterpartyOnDocumentIs409() throws Exception {
        UUID cp = counterparty("Wycofany");
        call(owner(post("/api/v1/inventory/counterparties/{id}/archive", cp)), status().isOk());
        JsonNode err = post(doc("WZ", cp.toString(), 1), status().isConflict());
        assertThat(err.get("code").asString()).isEqualTo("COUNTERPARTY_ARCHIVED");
        draft(doc("PZ", cp.toString(), 1), status().isConflict());
        call(owner(post("/api/v1/inventory/counterparties/{id}/restore", cp)), status().isOk());
        draft(doc("PZ", cp.toString(), 1), status().isOk());
    }

    @Test
    void blankCounterpartyClearsItAndOtherTypesStoreNone() throws Exception {
        UUID cp = counterparty("Do wyczyszczenia");
        Map<String, Object> d = doc("WZ", cp.toString(), 1);
        JsonNode saved = draft(d, status().isOk());
        assertThat(saved.get("counterpartyId").asString()).isEqualTo(cp.toString());
        d.put("id", saved.get("id").asString());
        d.put("counterpartyId", " ");
        JsonNode cleared = draft(d, status().isOk());
        assertThat(cleared.has("counterpartyId")).isFalse();

        Map<String, Object> rw = doc("RW", cp.toString(), 1);
        rw.put("reason", "DAMAGE");
        JsonNode other = draft(rw, status().isOk());
        assertThat(other.has("counterpartyId")).isFalse();
    }

    @Test
    void movementsShowCounterpartyAndFilterByIt() throws Exception {
        UUID cp = counterparty("Klient Ruchów");
        UUID another = counterparty("Inny Klient");
        post(doc("WZ", cp.toString(), 3), status().isOk());
        post(doc("WZ", another.toString(), 2), status().isOk());
        post(doc("WZ", null, 1), status().isOk());
        String url = "/api/v1/inventory/products/{id}/movements";
        JsonNode all = call(owner(get(url, product)), status().isOk());
        assertThat(all.get("totalElements").asInt()).isEqualTo(4);
        JsonNode filtered = call(owner(get(url + "?counterpartyId=" + cp, product)), status().isOk());
        assertThat(filtered.get("totalElements").asInt()).isEqualTo(1);
        JsonNode row = filtered.get("content").get(0);
        assertThat(row.get("counterpartyId").asString()).isEqualTo(cp.toString());
        assertThat(row.get("counterpartyName").asString()).isEqualTo("Klient Ruchów");
        assertThat(row.get("quantity").asInt()).isEqualTo(-3);
        assertThat(row.has("tradeOrderNumber")).isTrue();
        assertThat(row.get("tradeOrderNumber").isNull()).isTrue();
        call(owner(get(url + "?counterpartyId=garbage", product)), status().isBadRequest());

        // the number of the trade order comes through the number of the document
        jdbc.update("UPDATE stock_documents SET trade_order_no = 'ZS/2026/12/0042' WHERE owner_company_id = ? "
                + "AND type = 'WZ' AND counterparty_id = ?", company, cp);
        JsonNode linked = call(owner(get(url + "?counterpartyId=" + cp, product)), status().isOk());
        assertThat(linked.get("content").get(0).get("tradeOrderNumber").asString()).isEqualTo("ZS/2026/12/0042");
        assertThat(call(owner(get(url + "?counterpartyId=" + UUID.randomUUID(), product)), status().isOk())
                .get("content").isEmpty()).isTrue();
    }

    @Test
    void draftWhoseCounterpartyWasArchivedLaterCannotBePosted() throws Exception {
        UUID cp = counterparty("Archiwizowany po szkicu");
        Map<String, Object> d = doc("WZ", cp.toString(), 1);
        JsonNode saved = draft(d, status().isOk());
        call(owner(post("/api/v1/inventory/counterparties/{id}/archive", cp)), status().isOk());
        d.put("id", saved.get("id").asString());
        assertThat(post(d, status().isConflict()).get("code").asString()).isEqualTo("COUNTERPARTY_ARCHIVED");
    }

    @Test
    void cancelOfPostedWzStillWorksAfterCounterpartyWasArchived() throws Exception {
        UUID cp = counterparty("Archiwizowany po WZ");
        JsonNode posted = post(doc("WZ", cp.toString(), 4), status().isOk());
        call(owner(post("/api/v1/inventory/counterparties/{id}/archive", cp)), status().isOk());
        call(owner(post("/api/v1/inventory/documents/{id}/cancel", posted.get("id").asString()))
                .content("{\"reason\":\"pomyłka\"}"), status().is2xxSuccessful());
        assertThat(jdbc.queryForObject("SELECT status FROM stock_documents WHERE id = ?::uuid", String.class,
                posted.get("id").asString())).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT COALESCE(SUM(on_hand), 0) FROM batches WHERE offer_id = ?",
                Integer.class, product)).isEqualTo(50);
    }

    @Test
    void mmAndPwStoreNoCounterparty() throws Exception {
        UUID cp = counterparty("Bez MM i PW");
        for (String type : List.of("MM", "PW")) {
            Map<String, Object> d = doc(type, cp.toString(), 1);
            if ("MM".equals(type)) {
                d.put("targetWarehouseCode", whCode);
            }
            JsonNode saved = draft(d, status().isOk());
            assertThat(saved.has("counterpartyId")).as(type).isFalse();
            assertThat(jdbc.queryForObject("SELECT counterparty_id FROM stock_documents WHERE id = ?::uuid",
                    UUID.class, saved.get("id").asString())).as(type).isNull();
        }
    }
}
