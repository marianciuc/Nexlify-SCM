package com.marianciuc.nexifly.inventory.mixup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

import com.marianciuc.nexifly.inventory.location.LocationItBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Mix-up hints from a stocktake: shortage of X + surplus of the similar Y. */
class StocktakeMixupIT extends LocationItBase {

    UUID x;
    UUID y;
    String stocktakeId;
    String lineX;
    String lineY;

    @BeforeEach
    void stock() throws Exception {
        newCompany(true);
        x = product("MX-1");
        y = product("MX-2");
        jdbc.update("UPDATE products SET name = 'Taśma pakowa 48mm brąz', group_name = 'Taśmy' WHERE id = ?", x);
        jdbc.update("UPDATE products SET name = 'Taśma pakowa 48mm przezr.', group_name = 'Taśmy' WHERE id = ?", y);
        receive(x, "BX", 10, "A-01");
        receive(y, "BY", 3, "A-02");
        jdbc.update("UPDATE batches SET unit_cost = 2.0000 WHERE offer_id = ?", x);
        jdbc.update("UPDATE batches SET unit_cost = 3.5000 WHERE offer_id = ?", y);
        JsonNode sheet = call(owner(post("/api/v1/inventory/stocktakes")).content(
                "{\"warehouseCode\":\"%s\",\"blind\":true,\"counterName\":\"Ewa\"}".formatted(whCode)), status().isOk());
        stocktakeId = sheet.get("id").asString();
        lineX = lineId(sheet, "BX");
        lineY = lineId(sheet, "BY");
    }

    static String lineId(JsonNode sheet, String batchNo) {
        return StreamSupport.stream(sheet.get("lines").spliterator(), false)
                .filter(l -> l.get("batchNo").asString().equals(batchNo)).findFirst().orElseThrow().get("id").asString();
    }

    void count(int countedX, int countedY) throws Exception {
        call(owner(put("/api/v1/inventory/stocktakes/{id}/counts", stocktakeId)).content(
                "{\"counts\":{\"%s\":%d,\"%s\":%d}}".formatted(lineX, countedX, lineY, countedY)), status().isOk());
    }

    JsonNode hints() throws Exception {
        return call(owner(get("/api/v1/inventory/stocktakes/{id}/mixup-hints", stocktakeId)), status().isOk());
    }

    int onHand(UUID product) {
        return jdbc.queryForObject("SELECT sum(on_hand) FROM batches WHERE offer_id = ?", Integer.class, product);
    }

    @Test
    void pairFoundForShortageXSurplusY() throws Exception {
        count(6, 8); // X -4, Y +5
        JsonNode list = hints();
        assertThat(list).hasSize(1);
        JsonNode h = list.get(0);
        assertThat(h.get("status").asString()).isEqualTo("NEW");
        assertThat(h.get("source").asString()).isEqualTo("STOCKTAKE");
        assertThat(h.get("shortageProductId").asString()).isEqualTo(x.toString());
        assertThat(h.get("surplusProductId").asString()).isEqualTo(y.toString());
        assertThat(h.get("shortageQty").asInt()).isEqualTo(4);
        assertThat(h.get("surplusQty").asInt()).isEqualTo(5);
        assertThat(h.get("valueDiff").asString()).isEqualTo("6.00"); // 4 x (3.50 - 2.00)
        assertThat(h.get("score").asDouble()).isGreaterThanOrEqualTo(0.5);
        assertThat(h.get("stocktakeId").asString()).isEqualTo(stocktakeId);
        assertThat(h.get("shortageProductName").asString()).isEqualTo("Taśma pakowa 48mm brąz");
        assertThat(hints()).hasSize(1); // building again adds nothing
    }

    @Test
    void noPairWhenQuantitiesIncomparable() throws Exception {
        jdbc.update("UPDATE stocktake_lines SET expected = 3 WHERE id = ?::uuid", lineX);
        count(2, 43); // X -1, Y +40
        assertThat(hints()).isEmpty();
    }

    @Test
    void noPairForUnrelatedProducts() throws Exception {
        jdbc.update("UPDATE products SET name = 'Rękawice nitrylowe', group_name = 'Rękawice' WHERE id = ?", y);
        count(6, 8);
        assertThat(hints()).isEmpty();
    }

    @Test
    void dismissedPairIsNotOfferedAgainInSameStocktake() throws Exception {
        count(6, 8);
        String id = hints().get(0).get("id").asString();
        JsonNode dismissed = call(owner(post("/api/v1/inventory/mixup-hints/{id}/dismiss", id)), status().isOk());
        assertThat(dismissed.get("status").asString()).isEqualTo("DISMISSED");
        assertThat(dismissed.get("decidedBy").asString()).isEqualTo(USER.toString());
        assertThat(dismissed.get("decidedAt").asString()).isNotBlank();
        JsonNode again = hints();
        assertThat(again).hasSize(1);
        assertThat(again.get(0).get("status").asString()).isEqualTo("DISMISSED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mixup_hints WHERE stocktake_id = ?::uuid", Integer.class,
                stocktakeId)).isEqualTo(1);
        mvc.perform(owner(post("/api/v1/inventory/mixup-hints/{id}/accept", id))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIXUP_HINT_CLOSED"));
    }

    @Test
    void acceptedPairPostsCompensatedLines() throws Exception {
        count(6, 8);
        String id = hints().get(0).get("id").asString();
        JsonNode accepted = call(owner(post("/api/v1/inventory/mixup-hints/{id}/accept", id)), status().isOk());
        assertThat(accepted.get("status").asString()).isEqualTo("ACCEPTED");
        assertThat(accepted.get("decidedBy").asString()).isEqualTo(USER.toString());
        call(owner(post("/api/v1/inventory/stocktakes/{id}/post", stocktakeId)), status().isOk());

        UUID doc = jdbc.queryForObject("SELECT document_id FROM stocktakes WHERE id = ?::uuid", UUID.class, stocktakeId);
        JsonNode lines = call(owner(get("/api/v1/inventory/documents/{id}", doc)), status().isOk()).get("lines");
        assertThat(lines).hasSize(3);
        JsonNode shortage = line(lines, x, -4);
        JsonNode mixSurplus = line(lines, y, 4);
        JsonNode plain = line(lines, y, 1);
        assertThat(shortage.get("reason").asString()).isEqualTo("STOCKTAKE_MIXUP");
        assertThat(mixSurplus.get("reason").asString()).isEqualTo("STOCKTAKE_MIXUP");
        assertThat(plain.has("reason")).isFalse();
        assertThat(shortage.get("linkedLineId").asString()).isEqualTo(mixSurplus.get("id").asString());
        assertThat(mixSurplus.get("linkedLineId").asString()).isEqualTo(shortage.get("id").asString());
        assertThat(plain.has("linkedLineId")).isFalse();
        assertThat(onHand(x)).isEqualTo(6);
        assertThat(onHand(y)).isEqualTo(8);
        // each side at its own product cost: X 2.00, Y 3.50
        assertThat(shortage.get("unitCost").asString()).isEqualTo("2.00");
        assertThat(shortage.get("value").asString()).isEqualTo("-8.00");
        assertThat(mixSurplus.get("unitCost").asString()).isEqualTo("3.50");
        assertThat(mixSurplus.get("value").asString()).isEqualTo("14.00");
        assertThat(plain.get("value").asString()).isEqualTo("3.50");
        // compensated part 4 x (3.50 - 2.00) = 6.00, plus the ordinary +1 at 3.50
        assertThat(call(owner(get("/api/v1/inventory/documents/{id}", doc)), status().isOk()).get("value").asString())
                .isEqualTo("9.50");
        assertThat(movements(x)).containsExactly("INW:-4:6");
        assertThat(movements(y)).containsExactly("INW:5:8");
    }

    /** INW movements of the product's batches as {@code type:qty:balanceAfter}. */
    java.util.List<String> movements(UUID product) {
        return jdbc.queryForList("""
                SELECT m.document_type || ':' || m.quantity || ':' || m.balance_after FROM batch_movements m
                JOIN batches b ON b.id = m.batch_id WHERE b.offer_id = ? AND m.document_type = 'INW'""",
                String.class, product);
    }

    JsonNode inw() throws Exception {
        UUID doc = jdbc.queryForObject("SELECT document_id FROM stocktakes WHERE id = ?::uuid", UUID.class, stocktakeId);
        return call(owner(get("/api/v1/inventory/documents/{id}", doc)), status().isOk()).get("lines");
    }

    void recount(String line, int counted) throws Exception {
        call(owner(post("/api/v1/inventory/stocktakes/{id}/recount", stocktakeId)).content("{\"lineId\":\"%s\"}"
                .formatted(line)), status().isOk());
        call(owner(put("/api/v1/inventory/stocktakes/{id}/counts", stocktakeId))
                .content("{\"counts\":{\"%s\":%d}}".formatted(line, counted)), status().isOk());
    }

    @Test
    void recountAfterAcceptShrinksThePair() throws Exception {
        count(6, 8);
        call(owner(post("/api/v1/inventory/mixup-hints/{id}/accept", hints().get(0).get("id").asString())),
                status().isOk());
        recount(lineY, 6); // Y +3 now: only 3 units of the shortage of 4 are compensated
        call(owner(post("/api/v1/inventory/stocktakes/{id}/post", stocktakeId)), status().isOk());
        JsonNode lines = inw();
        assertThat(lines).hasSize(3);
        assertThat(line(lines, x, -3).get("reason").asString()).isEqualTo("STOCKTAKE_MIXUP");
        assertThat(line(lines, y, 3).get("reason").asString()).isEqualTo("STOCKTAKE_MIXUP");
        assertThat(line(lines, x, -1).has("reason")).isFalse();
    }

    @Test
    void recountThatChangesTheSignCompensatesNothing() throws Exception {
        count(6, 8);
        call(owner(post("/api/v1/inventory/mixup-hints/{id}/accept", hints().get(0).get("id").asString())),
                status().isOk());
        recount(lineY, 2); // Y is short now as well
        call(owner(post("/api/v1/inventory/stocktakes/{id}/post", stocktakeId)), status().isOk());
        JsonNode lines = inw();
        assertThat(StreamSupport.stream(lines.spliterator(), false).filter(l -> l.has("reason")).count()).isZero();
        assertThat(lines).hasSize(2);
    }

    @Test
    void acceptAfterThePostingIs409() throws Exception {
        count(6, 8);
        String id = hints().get(0).get("id").asString();
        call(owner(post("/api/v1/inventory/stocktakes/{id}/post", stocktakeId)), status().isOk());
        mvc.perform(owner(post("/api/v1/inventory/mixup-hints/{id}/accept", id))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MIXUP_HINT_CLOSED"));
    }

    @Test
    void postingWithoutAnyHintRequestBuildsTheHints() throws Exception {
        count(6, 8);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mixup_hints WHERE stocktake_id = ?::uuid", Integer.class,
                stocktakeId)).isZero();
        call(owner(post("/api/v1/inventory/stocktakes/{id}/post", stocktakeId)), status().isOk());
        assertThat(jdbc.queryForList("SELECT status FROM mixup_hints WHERE stocktake_id = ?::uuid", String.class,
                stocktakeId)).containsExactly("NEW");
    }

    @Test
    void oneShortageInTwoAcceptedPairsIsSplitInDecisionOrder() throws Exception {
        UUID z = product("MX-3");
        jdbc.update("UPDATE products SET name = 'Taśma pakowa 48mm biała', group_name = 'Taśmy', unit_cost = 4.00 WHERE id = ?", z);
        UUID place = jdbc.queryForObject(
                "SELECT id FROM warehouse_locations WHERE warehouse_id = ? AND code = 'A-02'", UUID.class, whId);
        call(owner(post("/api/v1/inventory/stocktakes/{id}/lines", stocktakeId))
                .content("{\"productId\":\"%s\",\"locationId\":\"%s\",\"counted\":3}".formatted(z, place)),
                status().isOk());
        count(4, 6); // X -6, Y +3, Z +3
        JsonNode list = hints();
        assertThat(list).hasSize(2);
        for (UUID surplus : new UUID[] {y, z}) { // Y decided first
            String id = StreamSupport.stream(list.spliterator(), false)
                    .filter(h -> h.get("surplusProductId").asString().equals(surplus.toString())).findFirst().orElseThrow()
                    .get("id").asString();
            call(owner(post("/api/v1/inventory/mixup-hints/{id}/accept", id)), status().isOk());
        }
        call(owner(post("/api/v1/inventory/stocktakes/{id}/post", stocktakeId)), status().isOk());
        JsonNode lines = inw();
        assertThat(lines).hasSize(4);
        java.util.List<JsonNode> shortages = StreamSupport.stream(lines.spliterator(), false)
                .filter(l -> l.get("productId").asString().equals(x.toString())).toList();
        assertThat(shortages).hasSize(2).allMatch(l -> l.get("quantity").asInt() == -3);
        assertThat(shortages.get(0).get("linkedLineId").asString()).isEqualTo(line(lines, y, 3).get("id").asString());
        assertThat(shortages.get(1).get("linkedLineId").asString()).isEqualTo(line(lines, z, 3).get("id").asString());
    }

    @Test
    void financeReadsAndDecides() throws Exception {
        count(6, 8);
        String id = hints().get(0).get("id").asString();
        mvc.perform(as(get("/api/v1/inventory/mixup-hints"), company, "COMPANY_FINANCE", "")).andExpect(status().isOk());
        mvc.perform(as(get("/api/v1/inventory/stocktakes/{id}/mixup-hints", stocktakeId), company, "COMPANY_FINANCE", ""))
                .andExpect(status().isOk());
        mvc.perform(as(post("/api/v1/inventory/mixup-hints/{id}/accept", id), company, "COMPANY_FINANCE", ""))
                .andExpect(status().isOk());
    }

    @Test
    void racingDecisionsHaveExactlyOneWinner() throws Exception {
        for (int round = 0; round < 6; round++) {
            UUID hint = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO mixup_hints (id, company_id, warehouse_id, source, shortage_product_id, surplus_product_id,
                                             shortage_qty, surplus_qty, score, value_diff, status, created_at)
                    VALUES (?, ?, ?, 'ISSUE_REFUSED', ?, ?, 1, 1, 0.60, 0, 'NEW', now())""", hint, company, whId, x, y);
            race(hint);
        }
    }

    @Test
    void racingDecisionsOnAStocktakeHintHaveExactlyOneWinner() throws Exception {
        count(6, 8);
        UUID hint = UUID.fromString(hints().get(0).get("id").asString());
        for (int round = 0; round < 6; round++) {
            jdbc.update("UPDATE mixup_hints SET status = 'NEW', decided_by = NULL, decided_at = NULL WHERE id = ?", hint);
            race(hint);
        }
    }

    void race(UUID hint) throws Exception {
        UUID[] users = {UUID.randomUUID(), UUID.randomUUID()};
        String[] actions = {"accept", "dismiss"};
        java.util.concurrent.CyclicBarrier gate = new java.util.concurrent.CyclicBarrier(2);
        int[] codes = new int[2];
        Thread[] threads = new Thread[2];
        for (int i = 0; i < 2; i++) {
            int n = i;
            threads[i] = new Thread(() -> {
                try {
                    gate.await();
                    codes[n] = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                                    .post("/api/v1/inventory/mixup-hints/{id}/" + actions[n], hint)
                                    .header("Authorization", com.marianciuc.nexifly.commons.test.TestJwts.bearer(
                                            users[n].toString(), company.toString(), ROLES, ""))
                                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON))
                            .andReturn().getResponse().getStatus();
                } catch (Exception e) {
                    codes[n] = -1;
                }
            });
            threads[i].start();
        }
        for (Thread t : threads) {
            t.join();
        }
        assertThat(codes).containsExactlyInAnyOrder(200, 409);
        int winner = codes[0] == 200 ? 0 : 1;
        Map<String, Object> row = jdbc.queryForMap("SELECT status, decided_by FROM mixup_hints WHERE id = ?", hint);
        assertThat(row.get("status")).isEqualTo(winner == 0 ? "ACCEPTED" : "DISMISSED");
        assertThat(row.get("decided_by")).isEqualTo(users[winner].toString());
    }

    @Test
    void aFailingHintRefreshDoesNotBlockThePosting() throws Exception {
        UUID z = product("MX-3");
        jdbc.update("UPDATE products SET name = 'Taśma pakowa 48mm biała', group_name = 'Taśmy', unit_cost = 4.00 WHERE id = ?", z);
        UUID place = jdbc.queryForObject(
                "SELECT id FROM warehouse_locations WHERE warehouse_id = ? AND code = 'A-02'", UUID.class, whId);
        call(owner(post("/api/v1/inventory/stocktakes/{id}/lines", stocktakeId))
                .content("{\"productId\":\"%s\",\"locationId\":\"%s\",\"counted\":3}".formatted(z, place)),
                status().isOk());
        count(4, 6); // X -6, Y +3, Z +3: hints X>Y and X>Z
        JsonNode list = hints();
        assertThat(list).hasSize(2);
        String forY = StreamSupport.stream(list.spliterator(), false)
                .filter(h -> h.get("surplusProductId").asString().equals(y.toString())).findFirst().orElseThrow()
                .get("id").asString();
        call(owner(post("/api/v1/inventory/mixup-hints/{id}/accept", forY)), status().isOk());
        String extraLine = jdbc.queryForObject("SELECT id::text FROM stocktake_lines WHERE stocktake_id = ?::uuid AND added",
                String.class, stocktakeId);
        recount(extraLine, 0); // the pair X>Z is gone: the refresh will DELETE its hint ...
        jdbc.execute("CREATE FUNCTION fail_hint_delete() RETURNS trigger AS $$ BEGIN RAISE EXCEPTION 'provoked'; END $$ "
                + "LANGUAGE plpgsql");
        jdbc.execute("CREATE TRIGGER t_fail_hint_delete BEFORE DELETE ON mixup_hints FOR EACH ROW "
                + "EXECUTE FUNCTION fail_hint_delete()"); // ... and that fails inside the posting
        try {
            call(owner(post("/api/v1/inventory/stocktakes/{id}/post", stocktakeId)), status().isOk());
        } finally {
            jdbc.execute("DROP TRIGGER t_fail_hint_delete ON mixup_hints");
            jdbc.execute("DROP FUNCTION fail_hint_delete()");
        }
        assertThat(jdbc.queryForObject("SELECT status FROM stocktakes WHERE id = ?::uuid", String.class, stocktakeId))
                .isEqualTo("POSTED");
        assertThat(onHand(x)).isEqualTo(4);
        assertThat(onHand(y)).isEqualTo(6);
        JsonNode lines = inw();
        assertThat(line(lines, x, -3).get("reason").asString()).isEqualTo("STOCKTAKE_MIXUP");
        assertThat(line(lines, y, 3).get("reason").asString()).isEqualTo("STOCKTAKE_MIXUP");
        assertThat(line(lines, x, -3).get("linkedLineId").asString()).isEqualTo(line(lines, y, 3).get("id").asString());
    }

    @Test
    void hintsOfAPostedStocktakeLeaveTheOpenListButStayReadable() throws Exception {
        count(6, 8);
        JsonNode open = hints();
        assertThat(open.get(0).get("decidable").asBoolean()).isTrue();
        assertThat(call(owner(get("/api/v1/inventory/mixup-hints").param("status", "NEW")), status().isOk())).hasSize(1);
        call(owner(post("/api/v1/inventory/stocktakes/{id}/post", stocktakeId)), status().isOk());
        assertThat(call(owner(get("/api/v1/inventory/mixup-hints").param("status", "NEW")), status().isOk())).isEmpty();
        assertThat(call(owner(get("/api/v1/inventory/mixup-hints")), status().isOk())).isEmpty();
        JsonNode all = call(owner(get("/api/v1/inventory/mixup-hints").param("status", "NEW")
                .param("includeClosed", "true")), status().isOk());
        assertThat(all).hasSize(1);
        assertThat(all.get(0).get("decidable").asBoolean()).isFalse();
        JsonNode ofStocktake = hints();
        assertThat(ofStocktake).hasSize(1);
        assertThat(ofStocktake.get(0).get("status").asString()).isEqualTo("NEW");
        assertThat(ofStocktake.get(0).get("decidable").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mixup_hints WHERE stocktake_id = ?::uuid", Integer.class,
                stocktakeId)).isEqualTo(1); // the nightly rule still finds the row
    }

    @Test
    void decidedHintsAreNotDecidableButListed() throws Exception {
        count(6, 8);
        String id = hints().get(0).get("id").asString();
        JsonNode accepted = call(owner(post("/api/v1/inventory/mixup-hints/{id}/accept", id)), status().isOk());
        assertThat(accepted.get("decidable").asBoolean()).isFalse();
        assertThat(call(owner(get("/api/v1/inventory/mixup-hints").param("status", "ACCEPTED")), status().isOk()))
                .hasSize(1);
    }

    static JsonNode line(JsonNode lines, UUID product, int qty) {
        return StreamSupport.stream(lines.spliterator(), false)
                .filter(l -> l.get("productId").asString().equals(product.toString()) && l.get("quantity").asInt() == qty)
                .findFirst().orElseThrow(() -> new AssertionError("no line " + product + " " + qty + " in " + lines));
    }

    @Test
    void notAcceptedPairPostsOrdinaryLines() throws Exception {
        count(6, 8);
        hints();
        call(owner(post("/api/v1/inventory/stocktakes/{id}/post", stocktakeId)), status().isOk());
        UUID doc = jdbc.queryForObject("SELECT document_id FROM stocktakes WHERE id = ?::uuid", UUID.class, stocktakeId);
        JsonNode lines = call(owner(get("/api/v1/inventory/documents/{id}", doc)), status().isOk()).get("lines");
        assertThat(lines).hasSize(2);
        assertThat(line(lines, x, -4).has("reason")).isFalse();
        assertThat(line(lines, y, 5).has("reason")).isFalse();
    }

    @Test
    void hintsNeverPostAnything() throws Exception {
        count(6, 8);
        String id = hints().get(0).get("id").asString();
        call(owner(post("/api/v1/inventory/mixup-hints/{id}/accept", id)), status().isOk());
        assertThat(onHand(x)).isEqualTo(10);
        assertThat(onHand(y)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_documents WHERE stocktake_id = ?::uuid", Integer.class,
                stocktakeId)).isZero();
        call(owner(post("/api/v1/inventory/stocktakes/{id}/post", stocktakeId)), status().isOk());
        assertThat(onHand(x)).isEqualTo(6);
        assertThat(onHand(y)).isEqualTo(8);
    }

    @Test
    void listFiltersByStatusAndWarehouse() throws Exception {
        count(6, 8);
        hints();
        JsonNode all = call(owner(get("/api/v1/inventory/mixup-hints").param("status", "NEW").param("warehouseId",
                whId.toString())), status().isOk());
        assertThat(all).hasSize(1);
        assertThat(call(owner(get("/api/v1/inventory/mixup-hints").param("status", "ACCEPTED")), status().isOk())).isEmpty();
        mvc.perform(owner(get("/api/v1/inventory/mixup-hints").param("status", "BOGUS"))).andExpect(status().isBadRequest());
        assertThat(call(of(UUID.randomUUID(), get("/api/v1/inventory/mixup-hints")), status().isOk())).isEmpty();
    }

    @Test
    void hintViewNamesTheSourceStocktakeAndWarehouse() throws Exception {
        count(6, 8);
        JsonNode h = hints().get(0);
        String number = jdbc.queryForObject("SELECT number FROM stocktakes WHERE id = ?::uuid", String.class, stocktakeId);
        assertThat(h.get("stocktakeNumber").asString()).isEqualTo(number);
        assertThat(h.get("warehouseCode").asString()).isEqualTo(whCode);
        assertThat(h.get("stocktakeStartedAt").asString()).isNotBlank();
        assertThat(h.has("stocktakePostedAt")).isFalse();
        JsonNode listed = call(owner(get("/api/v1/inventory/mixup-hints")), status().isOk()).get(0);
        assertThat(listed.get("stocktakeNumber").asString()).isEqualTo(number);
        assertThat(listed.get("warehouseCode").asString()).isEqualTo(whCode);
        assertThat(listed.get("stocktakeStartedAt").asString()).isEqualTo(h.get("stocktakeStartedAt").asString());
        call(owner(post("/api/v1/inventory/stocktakes/{id}/post", stocktakeId)), status().isOk());
        JsonNode closed = call(owner(get("/api/v1/inventory/mixup-hints").param("includeClosed", "true")), status().isOk())
                .get(0);
        assertThat(closed.get("stocktakePostedAt").asString()).isNotBlank();
    }

    @Test
    void listIsCappedNewestFirstAndKeepsItsArrayShape() throws Exception {
        count(6, 8);
        hints();
        UUID other = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO mixup_hints (id, company_id, warehouse_id, source, shortage_product_id, surplus_product_id,
                                         shortage_qty, surplus_qty, score, status, created_at)
                VALUES (?, ?, ?, 'ISSUE_REFUSED', ?, ?, 1, 1, 0.60, 'NEW', now() + interval '1 hour')""", other, company,
                whId, x, y);
        JsonNode one = call(owner(get("/api/v1/inventory/mixup-hints").param("limit", "1")), status().isOk());
        assertThat(one).hasSize(1);
        assertThat(one.get(0).get("id").asString()).isEqualTo(other.toString());
        assertThat(one.get(0).has("stocktakeNumber")).isFalse(); // a movement hint has no stocktake
        assertThat(one.get(0).get("warehouseCode").asString()).isEqualTo(whCode);
        assertThat(call(owner(get("/api/v1/inventory/mixup-hints")), status().isOk())).hasSize(2);
        assertThat(call(owner(get("/api/v1/inventory/mixup-hints").param("limit", "0")), status().isOk())).hasSize(1);
    }

    @Test
    void foreignHintIs404() throws Exception {
        count(6, 8);
        String id = hints().get(0).get("id").asString();
        mvc.perform(of(UUID.randomUUID(), post("/api/v1/inventory/mixup-hints/{id}/accept", id)))
                .andExpect(status().isNotFound());
        mvc.perform(of(UUID.randomUUID(), post("/api/v1/inventory/mixup-hints/{id}/dismiss", id)))
                .andExpect(status().isNotFound());
        mvc.perform(of(UUID.randomUUID(), get("/api/v1/inventory/stocktakes/{id}/mixup-hints", stocktakeId)))
                .andExpect(status().isNotFound());
        mvc.perform(owner(post("/api/v1/inventory/mixup-hints/{id}/accept", UUID.randomUUID())))
                .andExpect(status().isNotFound());
    }

    @Test
    void operatorCannotDecide() throws Exception {
        count(6, 8);
        String id = hints().get(0).get("id").asString();
        mvc.perform(as(post("/api/v1/inventory/mixup-hints/{id}/accept", id), company, "WAREHOUSE_OPERATOR", ""))
                .andExpect(status().isForbidden());
        mvc.perform(as(post("/api/v1/inventory/mixup-hints/{id}/dismiss", id), company, "WAREHOUSE_OPERATOR", ""))
                .andExpect(status().isForbidden());
        // an operator reads them
        mvc.perform(as(get("/api/v1/inventory/mixup-hints"), company, "WAREHOUSE_OPERATOR", "")).andExpect(status().isOk());
        // a company admin decides
        mvc.perform(as(post("/api/v1/inventory/mixup-hints/{id}/dismiss", id), company, "COMPANY_ADMIN", ""))
                .andExpect(status().isOk());
    }

    @Test
    void extraLineSurplusPairsWithShortage() throws Exception {
        UUID z = product("MX-3");
        jdbc.update("UPDATE products SET name = 'Taśma pakowa 48mm biała', group_name = 'Taśmy', unit_cost = 4.00 WHERE id = ?", z);
        UUID place = jdbc.queryForObject(
                "SELECT id FROM warehouse_locations WHERE warehouse_id = ? AND code = 'A-02'", UUID.class, whId);
        call(owner(post("/api/v1/inventory/stocktakes/{id}/lines", stocktakeId))
                .content("{\"productId\":\"%s\",\"locationId\":\"%s\",\"counted\":4}".formatted(z, place)), status().isOk());
        count(6, 3); // X -4; Y even; Z +4 as an extra line
        JsonNode list = hints();
        assertThat(list).hasSize(1);
        assertThat(list.get(0).get("surplusProductId").asString()).isEqualTo(z.toString());
        assertThat(list.get(0).get("valueDiff").asString()).isEqualTo("8.00"); // 4 x (4.00 - 2.00)
    }
}
