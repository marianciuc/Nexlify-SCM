package com.marianciuc.nexifly.inventory.location;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/** Zones and locations on the real schema; every test runs in its own company and warehouse. */
class LocationApiIT extends LocationItBase {

    String zonesUrl() {
        return "/api/v1/inventory/warehouses/" + whId + "/zones";
    }

    String locationsUrl() {
        return "/api/v1/inventory/warehouses/" + whId + "/locations";
    }

    String zone(String code, String name, String kind) throws Exception {
        JsonNode z = call(owner(post(zonesUrl())).content(
                "{\"code\":\"%s\",\"name\":\"%s\",\"kind\":\"%s\"}".formatted(code, name, kind)), status().isCreated());
        return z.get("id").asString();
    }

    String location(String code, String zoneId) throws Exception {
        JsonNode l = call(owner(post(locationsUrl())).content(
                "{\"code\":\"%s\",\"zoneId\":\"%s\"}".formatted(code, zoneId)), status().isCreated());
        return l.get("id").asString();
    }

    MockHttpServletRequestBuilder operator(MockHttpServletRequestBuilder b) {
        return as(b, company, "WAREHOUSE_OPERATOR", "");
    }

    @Test
    void proPlanCreatesZoneAndLocation() throws Exception {
        newCompany(true);
        String zoneId = zone("b", "Regał B", "STORAGE");
        call(owner(post(zonesUrl())).content("{\"code\":\"B\",\"name\":\"Inny\"}"), status().isConflict());
        JsonNode created = call(owner(post(locationsUrl())).content(
                "{\"code\":\"B-01\",\"zoneId\":\"%s\"}".formatted(zoneId)), status().isCreated());
        assertThat(created.get("zoneCode").asString()).isEqualTo("B");
        assertThat(created.get("active").asBoolean()).isTrue();
        assertThat(created.get("isDefault").asBoolean()).isFalse();
        mvc.perform(owner(post(locationsUrl())).content("{\"code\":\"B-01\",\"zoneId\":\"%s\"}".formatted(zoneId)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LOCATION_CODE_EXISTS"));
        mvc.perform(owner(post(locationsUrl())).content("{\"code\":\"b 01\",\"zoneId\":\"%s\"}".formatted(zoneId)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(owner(post(zonesUrl())).content("{\"code\":\"Q\",\"kind\":\"BOGUS\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(owner(post(locationsUrl())).content("{\"code\":\"B-02\",\"zoneId\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("LOCATION_NOT_FOUND"));
        mvc.perform(owner(post(locationsUrl())).content("{\"code\":\"B-02\",\"zoneId\":\"nope\"}"))
                .andExpect(status().isNotFound());

        // update: rename, re-zone, reactivate; code clash
        String other = zone("C", "Regał C", "QUARANTINE");
        String second = location("B-02", zoneId);
        JsonNode renamed = call(owner(put(locationsUrl() + "/" + second)).content(
                "{\"code\":\"c-02\",\"zoneId\":\"%s\",\"active\":true}".formatted(other)), status().isOk());
        assertThat(renamed.get("code").asString()).isEqualTo("C-02");
        assertThat(renamed.get("zoneCode").asString()).isEqualTo("C");
        mvc.perform(owner(put(locationsUrl() + "/" + second)).content("{\"code\":\"B-01\"}"))
                .andExpect(status().isConflict());
        mvc.perform(owner(put(locationsUrl() + "/" + UUID.randomUUID())).content("{}"))
                .andExpect(status().isNotFound());
        JsonNode untouched = call(owner(put(locationsUrl() + "/" + second)).content("{}"), status().isOk());
        assertThat(untouched.get("code").asString()).isEqualTo("C-02");

        // zone update
        JsonNode z = call(owner(put(zonesUrl() + "/" + zoneId)).content("{\"code\":\"BB\",\"name\":\"Nowa\",\"kind\":\"SHIPPING\"}"),
                status().isOk());
        assertThat(z.get("code").asString()).isEqualTo("BB");
        assertThat(z.get("kind").asString()).isEqualTo("SHIPPING");
        mvc.perform(owner(put(zonesUrl() + "/" + zoneId)).content("{\"code\":\"C\"}")).andExpect(status().isConflict());
        JsonNode same = call(owner(put(zonesUrl() + "/" + zoneId)).content("{\"code\":\"BB\"}"), status().isOk());
        assertThat(same.get("name").asString()).isEqualTo("Nowa");
        mvc.perform(owner(put(zonesUrl() + "/" + UUID.randomUUID())).content("{}")).andExpect(status().isNotFound());
        call(owner(put(zonesUrl() + "/" + zoneId)), status().isBadRequest());

        // another company sees nothing of it
        mvc.perform(of(UUID.randomUUID(), get(locationsUrl()))).andExpect(status().isNotFound());
        mvc.perform(of(UUID.randomUUID(), post(zonesUrl())).content("{\"code\":\"Z\"}")).andExpect(status().isPaymentRequired());
    }

    @Test
    void startPlanGets402OnWrite() throws Exception {
        newCompany(false);
        mvc.perform(owner(post(zonesUrl())).content("{\"code\":\"B\"}")).andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("FEATURE_NOT_IN_PLAN"));
        String defaultId = byCode(locations(), "PRZYJĘCIA").get("id").asString();
        mvc.perform(owner(post(locationsUrl())).content("{\"code\":\"B-1\",\"zoneId\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isPaymentRequired());
        mvc.perform(owner(put(locationsUrl() + "/" + defaultId)).content("{\"active\":false}"))
                .andExpect(status().isPaymentRequired());
        mvc.perform(owner(put(zonesUrl() + "/" + UUID.randomUUID())).content("{}")).andExpect(status().isPaymentRequired());
        mvc.perform(owner(post("/api/v1/inventory/batches/{id}/move", UUID.randomUUID()))
                .content("{\"locationId\":\"" + defaultId + "\"}")).andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("FEATURE_NOT_IN_PLAN"));
        JsonNode list = locations();
        assertThat(list).hasSize(1);
        assertThat(list.get(0).get("isDefault").asBoolean()).isTrue();
        assertThat(list.get(0).get("zoneCode").asString()).isEqualTo("PRZYJĘCIA");
        assertThat(byCode(zones(), "PRZYJĘCIA").get("kind").asString()).isEqualTo("RECEIVING");
    }

    @Test
    void operatorReadsButCannotWrite() throws Exception {
        newCompany(true);
        mvc.perform(operator(get(zonesUrl()))).andExpect(status().isOk());
        mvc.perform(operator(get(locationsUrl()))).andExpect(status().isOk());
        mvc.perform(operator(post(zonesUrl())).content("{\"code\":\"B\"}")).andExpect(status().isForbidden());
        mvc.perform(of(company, get("/api/v1/inventory/warehouses/{id}/zones", "not-a-uuid"))).andExpect(status().isNotFound());
    }

    @Test
    void receiptOnStartPlanGoesToDefault() throws Exception {
        newCompany(false);
        UUID id = receive(product("S-1"), "B1", 5, "B-07");
        assertThat(batch(id).get("location").asString()).isEqualTo("PRZYJĘCIA");
        assertThat(hasCode(locations(), "B-07")).isFalse();
    }

    @Test
    void receiptOnProCreatesUnknownLocation() throws Exception {
        newCompany(true);
        UUID p = product("P-1");
        UUID id = receive(p, "B1", 5, "B-07");
        assertThat(batch(id).get("location").asString()).isEqualTo("B-07");
        JsonNode created = byCode(locations(), "B-07");
        assertThat(created.get("zoneCode").asString()).isEqualTo("B");
        assertThat(hasCode(zones(), "B")).isTrue();
        // existing code (also typed in lower case) is reused, blank and malformed codes go to the default
        assertThat(batch(receive(p, "B2", 1, " b-07 ")).get("location").asString()).isEqualTo("B-07");
        assertThat(batch(receive(p, "B3", 1, "")).get("location").asString()).isEqualTo("PRZYJĘCIA");
        assertThat(batch(receive(p, "B4", 1, "no way!")).get("location").asString()).isEqualTo("PRZYJĘCIA");
        assertThat(batch(receive(p, "B5", 1, null)).get("location").asString()).isEqualTo("PRZYJĘCIA");
        assertThat(batch(receive(p, "B6", 1, "NODASH")).get("location").asString()).isEqualTo("NODASH");
        assertThat(byCode(locations(), "NODASH").get("zoneCode").asString()).isEqualTo("NODASH");
    }

    @Test
    void relocationShowsInProductMovementsAndIsNoDocument() throws Exception {
        newCompany(true);
        UUID p = product("RL-1");
        UUID id = receive(p, "B1", 7, null);
        String url = "/api/v1/inventory/products/" + p + "/movements";
        int receipts = call(owner(get(url)), status().isOk()).get("content").size();
        String target = location("R-01", zone("R", "Strefa R", "STORAGE"));
        call(owner(post("/api/v1/inventory/batches/{id}/move", id)).content("{\"locationId\":\"" + target + "\"}"),
                status().isOk());
        JsonNode rows = call(owner(get(url)), status().isOk()).get("content");
        assertThat(rows).hasSize(receipts + 1);
        assertThat(rows.get(0).get("kind").asString()).isEqualTo("RELOCATE");
        assertThat(rows.get(0).get("quantity").asInt()).isZero();
        assertThat(StreamSupport.stream(rows.spliterator(), false).filter(r -> r.get("kind").asString().equals("RECEIPT")))
                .hasSize(receipts);
        mvc.perform(owner(get("/api/v1/inventory/documents/RELOCATE/pdf")).accept(org.springframework.http.MediaType.APPLICATION_PDF)).andExpect(status().isNotFound());
    }

    @Test
    void overlongLocationTextIsValidationNotAConstraintError() throws Exception {
        newCompany(true);
        UUID p = product("LL-1");
        String longCode = "L".repeat(65);
        String doc = """
                {"type":"PZ","warehouseCode":"%s","date":"%s","supplierName":"D","supplierDocNo":"1","costs":[],
                 "lines":[{"id":"l1","productId":"%s","batchNo":"B1","quantity":1,"price":"1.00","location":"%s"}]}"""
                .formatted(whCode, java.time.LocalDate.now(com.marianciuc.nexifly.commons.time.NexlifyTime.ZONE), p, longCode);
        mvc.perform(owner(post("/api/v1/inventory/documents")).content(doc)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("DOCUMENT_INVALID"));
    }

    @Test
    void inactiveLocationReceivesNothing() throws Exception {
        newCompany(true);
        UUID p = product("I-1");
        String zoneId = zone("D", "Strefa D", "STORAGE");
        String loc = location("D-01", zoneId);
        call(owner(put(locationsUrl() + "/" + loc)).content("{\"active\":false}"), status().isOk());
        assertThat(batch(receive(p, "B1", 3, "D-01")).get("location").asString()).isEqualTo("PRZYJĘCIA");
    }

    @Test
    void moveBatchWritesRelocateMovement() throws Exception {
        newCompany(true);
        UUID p = product("M-1");
        UUID id = receive(p, "B1", 7, null);
        String zoneId = zone("E", "Strefa E", "STORAGE");
        String target = location("E-01", zoneId);
        int versionBefore = jdbc.queryForObject("SELECT version FROM batches WHERE id = ?", Integer.class, id);

        mvc.perform(owner(post("/api/v1/inventory/batches/{id}/move", id)).content("{\"locationId\":\"" + target + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.location").value("E-01"));
        JsonNode view = batch(id);
        assertThat(view.get("location").asString()).isEqualTo("E-01");
        JsonNode last = view.get("movements").get(view.get("movements").size() - 1);
        assertThat(last.get("documentType").asString()).isEqualTo("RELOCATE");
        assertThat(last.get("quantity").asInt()).isZero();
        assertThat(last.get("balanceAfter").asInt()).isEqualTo(7);
        assertThat(last.get("target").asString()).isEqualTo("PRZYJĘCIA → E-01");
        assertThat(jdbc.queryForObject("SELECT version FROM batches WHERE id = ?", Integer.class, id))
                .isEqualTo(versionBefore + 1);

        // same place again is a no-op: no second line on the card
        mvc.perform(owner(post("/api/v1/inventory/batches/{id}/move", id)).content("{\"locationId\":\"" + target + "\"}"))
                .andExpect(status().isOk());
        assertThat(batch(id).get("movements")).hasSize(view.get("movements").size());
        assertThat(batch(id).get("onHand").asInt()).isEqualTo(7);
    }

    @Test
    void moveToForeignOrInactiveLocationIs404() throws Exception {
        newCompany(true);
        UUID p = product("N-1");
        UUID id = receive(p, "B1", 7, null);
        String zoneId = zone("F", "Strefa F", "STORAGE");
        String inactive = location("F-01", zoneId);
        call(owner(put(locationsUrl() + "/" + inactive)).content("{\"active\":false}"), status().isOk());
        String move = "/api/v1/inventory/batches/" + id + "/move";
        mvc.perform(owner(post(move)).content("{\"locationId\":\"" + inactive + "\"}")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("LOCATION_NOT_FOUND"));
        mvc.perform(owner(post(move)).content("{\"locationId\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(owner(post(move)).content("{}")).andExpect(status().isNotFound());

        // a location of another company, and one of another warehouse of the same company
        UUID foreign = UUID.randomUUID();
        plan(foreign, true);
        UUID foreignWh = warehouse(foreign, "F" + foreign.toString().substring(0, 6).toUpperCase());
        String foreignLoc = call(of(foreign, get("/api/v1/inventory/warehouses/{id}/locations", foreignWh)),
                status().isOk()).get(0).get("id").asString();
        mvc.perform(owner(post(move)).content("{\"locationId\":\"" + foreignLoc + "\"}")).andExpect(status().isNotFound());
        UUID second = warehouse(company, "Q" + company.toString().substring(0, 6).toUpperCase());
        String secondLoc = call(owner(get("/api/v1/inventory/warehouses/{id}/locations", second)), status().isOk())
                .get(0).get("id").asString();
        mvc.perform(owner(post(move)).content("{\"locationId\":\"" + secondLoc + "\"}")).andExpect(status().isNotFound());

        // another company's batch is invisible
        mvc.perform(of(foreign, post(move)).content("{\"locationId\":\"" + foreignLoc + "\"}"))
                .andExpect(status().isNotFound());
        assertThat(batch(id).get("location").asString()).isEqualTo("PRZYJĘCIA");
    }

    @Test
    void deactivateWithStockIs409() throws Exception {
        newCompany(true);
        UUID p = product("D-1");
        receive(p, "B1", 4, "G-01");
        JsonNode g = byCode(locations(), "G-01");
        mvc.perform(owner(put(locationsUrl() + "/" + g.get("id").asString())).content("{\"active\":false}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LOCATION_HAS_STOCK"));
        // the default location is never deactivated or renamed, empty or not
        String def = byCode(locations(), "PRZYJĘCIA").get("id").asString();
        mvc.perform(owner(put(locationsUrl() + "/" + def)).content("{\"active\":false}")).andExpect(status().isBadRequest());
        mvc.perform(owner(put(locationsUrl() + "/" + def)).content("{\"code\":\"INNA\"}")).andExpect(status().isBadRequest());
        // an empty location can be switched off and on again
        String zoneId = zone("H", "Strefa H", "STORAGE");
        String empty = location("H-01", zoneId);
        call(owner(put(locationsUrl() + "/" + empty)).content("{\"active\":false}"), status().isOk());
        assertThat(byCode(locations(), "H-01").get("active").asBoolean()).isFalse();
        call(owner(put(locationsUrl() + "/" + empty)).content("{\"active\":true}"), status().isOk());
        assertThat(byCode(locations(), "H-01").get("active").asBoolean()).isTrue();
    }

    @Test
    void newWarehouseHasDefaultLocation() throws Exception {
        newCompany(false);
        JsonNode list = call(owner(get("/api/v1/warehouses")), status().isOk());
        JsonNode mine = StreamSupport.stream(list.spliterator(), false)
                .filter(w -> w.get("code").asString().equals(whCode)).findFirst().orElseThrow();
        // the request carried zones "X1, X2": ignored, the response lists the zone codes
        assertThat(mine.get("zones").asString()).isEqualTo("PRZYJĘCIA");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM warehouse_locations WHERE warehouse_id = ? AND is_default",
                Integer.class, whId)).isEqualTo(1);
        assertThat(byCode(locations(), "PRZYJĘCIA").get("isDefault").asBoolean()).isTrue();

        newCompany(true);
        UUID second = warehouse(company, "W" + company.toString().substring(0, 6).toUpperCase());
        call(owner(put("/api/v1/warehouses/{id}", second)).content("{\"code\":\"%s\",\"name\":\"Zmiana\",\"zones\":\"Z\"}"
                .formatted("W" + company.toString().substring(0, 6).toUpperCase())), status().isOk());
        JsonNode zonesOf = call(owner(get("/api/v1/inventory/warehouses/{id}/zones", second)), status().isOk());
        assertThat(zonesOf).hasSize(1);
        JsonNode both = call(owner(get("/api/v1/warehouses")), status().isOk());
        assertThat(StreamSupport.stream(both.spliterator(), false).map(w -> w.get("zones").asString())).containsOnly("PRZYJĘCIA");
    }

    @Test
    void batchDtoStillReturnsLocationString() throws Exception {
        JsonNode list = call(warehouse(get("/api/v1/inventory/batches")), status().isOk());
        assertThat(list.size()).isPositive();
        for (JsonNode b : list) {
            assertThat(b.get("location").isString()).isTrue();
            assertThat(b.get("location").asString()).isNotBlank();
        }
        assertThat(StreamSupport.stream(list.spliterator(), false).map(b -> b.get("location").asString()))
                .anyMatch(l -> l.matches("[A-Z]-\\d\\d-\\d\\d"));
    }

    @Test
    void downgradedCompanyKeepsPlacements() throws Exception {
        newCompany(true);
        UUID p = product("DG-1");
        UUID id = receive(p, "B1", 3, "B-07");
        plan(company, false);
        assertThat(batch(id).get("location").asString()).isEqualTo("B-07");
        assertThat(hasCode(locations(), "B-07")).isTrue();
        mvc.perform(owner(post(locationsUrl())).content("{\"code\":\"B-08\",\"zoneId\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isPaymentRequired()).andExpect(jsonPath("$.code").value("FEATURE_NOT_IN_PLAN"));
        // receipts after the downgrade fall back to the default; the existing location still takes its own code
        assertThat(batch(receive(p, "B2", 1, "C-01")).get("location").asString()).isEqualTo("PRZYJĘCIA");
        assertThat(batch(receive(p, "B3", 1, "B-07")).get("location").asString()).isEqualTo("B-07");
    }

    @Test
    void everyInsertPathLeavesALocation() throws Exception {
        newCompany(true);
        UUID p = product("TR-1");
        // legacy writer: only the dead text column, no location_id
        UUID legacy = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, received_at, location,
                                     received, on_hand, unit_cost)
                VALUES (?, ?, ?, ?, 'LEG', now(), 'K-3-4', 1, 1, 1.00)""", legacy, company, p, whId);
        assertThat(jdbc.queryForObject("""
                SELECT c.code || '/' || z.code FROM batches b JOIN warehouse_locations c ON c.id = b.location_id
                JOIN warehouse_zones z ON z.id = c.zone_id WHERE b.id = ?""", String.class, legacy)).isEqualTo("K-3-4/K");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM batches WHERE location_id IS NULL", Integer.class)).isZero();
    }
}
