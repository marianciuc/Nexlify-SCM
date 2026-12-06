package com.marianciuc.nexifly.inventory.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.ZoneId;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class TransferIT extends IntegrationTestBase {

    static final String SEED_IN_TRANSIT = "70000000-0000-0000-0000-000000000019";
    /** RN-2607 (Rękawice nitrylowe M) in SZC1 — FEFO first batch of the offer there. */
    static final String RN_SZC1 = "40000000-0000-0000-0000-000000000010";
    static final String POZ1 = "10000000-0000-0000-0000-000000000003";
    static final String RN_OFFER = "30000000-0000-0000-0000-000000000007";

    @Autowired
    JdbcTemplate jdbc;

    private int batch(String id, String column) {
        return jdbc.queryForObject("SELECT " + column + " FROM batches WHERE id = ?::uuid", Integer.class, id);
    }

    private static String neededBy(int days) {
        return LocalDate.now(ZoneId.of("Europe/Warsaw")).plusDays(days).toString();
    }

    private String create(int quantity, int days) throws Exception {
        String body = """
                {"from":"SZC1","to":"POZ1","productName":"Rękawice nitrylowe M, 100 szt.","quantity":%d,"neededBy":"%s"}
                """.formatted(quantity, neededBy(days));
        String json = mvc.perform(warehouse(post("/api/v1/inventory/transfers")).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andExpect(jsonPath("$.number").value(startsWith("MM/")))
                .andExpect(jsonPath("$.from").value("SZC1"))
                .andExpect(jsonPath("$.to").value("POZ1"))
                .andExpect(jsonPath("$.quantity").value(quantity))
                .andExpect(jsonPath("$.price").value("150.00"))
                .andExpect(jsonPath("$.unitCostBefore").value("15.20"))
                .andExpect(jsonPath("$.neededBy").value(neededBy(days)))
                .andExpect(jsonPath("$.createdAt").isString())
                .andExpect(jsonPath("$.receivedQuantity").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.id");
    }

    private long outbox(String eventType, String aggregateId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE event_type = ? AND aggregate_id = ?::uuid",
                Long.class, eventType, aggregateId);
    }

    @Test
    void listAndDetailMatchTheWarehouseTransferShape() throws Exception {
        mvc.perform(warehouse(get("/api/v1/inventory/transfers")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.number == 'MM/2026/11/0019')].status").value(contains("IN_TRANSIT")))
                .andExpect(jsonPath("$[?(@.number == 'MM/2026/11/0018')].status").value(contains("RECEIVED")))
                .andExpect(jsonPath("$[?(@.number == 'MM/2026/11/0018')].mmIn").value(contains("MM/SZC1/2026/11/0018")));
        mvc.perform(warehouse(get("/api/v1/inventory/transfers/{id}", SEED_IN_TRANSIT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(SEED_IN_TRANSIT))
                .andExpect(jsonPath("$.from").value("SZC1"))
                .andExpect(jsonPath("$.to").value("WAW1"))
                .andExpect(jsonPath("$.productName").value("Środek czyszczący ChemPol Pro 5 l"))
                .andExpect(jsonPath("$.price").value("150.00"))
                .andExpect(jsonPath("$.unitCostBefore").value("24.60"))
                .andExpect(jsonPath("$.unitCostAfter").value("25.85"))
                .andExpect(jsonPath("$.vehicle.plate").value("ZS 4521K"))
                .andExpect(jsonPath("$.vehicle.type").value("SEMI"))
                .andExpect(jsonPath("$.tripNo").value("TR-0412"))
                .andExpect(jsonPath("$.mmOut").value("MM/SZC1/2026/11/0019"))
                .andExpect(jsonPath("$.eta").isString())
                .andExpect(jsonPath("$.mmIn").doesNotExist());
    }

    @Test
    void createReservesDispatchMovesOutAndReceiveLandsInDestination() throws Exception {
        int reservedBefore = batch(RN_SZC1, "reserved");
        int onHandBefore = batch(RN_SZC1, "on_hand");
        String id = create(10, 5);
        assertThat(batch(RN_SZC1, "reserved")).isEqualTo(reservedBefore + 10);

        mvc.perform(warehouse(post("/api/v1/inventory/transfers/{id}/dispatch", id)).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_TRANSIT"))
                .andExpect(jsonPath("$.mmOut").value(startsWith("MM/SZC1/")))
                .andExpect(jsonPath("$.issuedAt").isString());
        assertThat(batch(RN_SZC1, "reserved")).isEqualTo(reservedBefore);
        assertThat(batch(RN_SZC1, "on_hand")).isEqualTo(onHandBefore - 10);
        assertThat(outbox("StockTransferDispatched", id)).isEqualTo(1);

        mvc.perform(warehouse(post("/api/v1/inventory/transfers/{id}/receive", id))
                        .content("{\"receivedQuantity\":8,\"note\":\"2 kartony uszkodzone\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RECEIVED_WITH_DISCREPANCY"))
                .andExpect(jsonPath("$.receivedQuantity").value(8))
                .andExpect(jsonPath("$.discrepancyNote").value("2 kartony uszkodzone"))
                .andExpect(jsonPath("$.mmIn").value(startsWith("MM/POZ1/")))
                .andExpect(jsonPath("$.receivedAt").isString());
        Integer landed = jdbc.queryForObject("""
                SELECT on_hand FROM batches WHERE warehouse_id = ?::uuid AND offer_id = ?::uuid AND batch_no = 'RN-2607'
                """, Integer.class, POZ1, RN_OFFER);
        assertThat(landed).isEqualTo(8);
        String cost = jdbc.queryForObject("""
                SELECT unit_cost::text FROM batches WHERE warehouse_id = ?::uuid AND offer_id = ?::uuid AND batch_no = 'RN-2607'
                """, String.class, POZ1, RN_OFFER);
        assertThat(cost).isEqualTo("15.2000");
        assertThat(jdbc.queryForObject("""
                SELECT c.code FROM batches b JOIN warehouse_locations c ON c.id = b.location_id
                WHERE b.warehouse_id = ?::uuid AND b.offer_id = ?::uuid AND b.batch_no = 'RN-2607'
                """, String.class, POZ1, RN_OFFER)).isEqualTo("PRZYJĘCIA");
        assertThat(outbox("StockTransferReceived", id)).isEqualTo(1);

        mvc.perform(warehouse(post("/api/v1/inventory/transfers/{id}/receive", id)).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TRANSFER_INVALID_TRANSITION"));
    }

    @Test
    void cancelBeforeDispatchReleasesTheReservation() throws Exception {
        int reservedBefore = batch(RN_SZC1, "reserved");
        String id = create(5, 4);
        assertThat(batch(RN_SZC1, "reserved")).isEqualTo(reservedBefore + 5);
        mvc.perform(warehouse(post("/api/v1/inventory/transfers/{id}/cancel", id)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(batch(RN_SZC1, "reserved")).isEqualTo(reservedBefore);
        mvc.perform(warehouse(post("/api/v1/inventory/transfers/{id}/cancel", id)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TRANSFER_INVALID_TRANSITION"));
        mvc.perform(warehouse(post("/api/v1/inventory/transfers/{id}/cancel", SEED_IN_TRANSIT)))
                .andExpect(status().isConflict());
    }

    @Test
    void transferFromAWarehouseWithoutStockIsAnUnknownProductNotAServerError() throws Exception {
        java.util.UUID empty = java.util.UUID.randomUUID();
        jdbc.update("INSERT INTO warehouses (id, owner_company_id, code, name) VALUES (?, ?, 'EMPTY1', 'Pusty')",
                empty, AGRO);
        mvc.perform(warehouse(post("/api/v1/inventory/transfers")).content("""
                        {"from":"EMPTY1","to":"WAW1","productName":"Folia stretch","quantity":1,"neededBy":"%s"}
                        """.formatted(neededBy(5))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRANSFER_PRODUCT_UNKNOWN"));
    }

    @Test
    void rejectsUninsertableUnknownAndOversizedRequests() throws Exception {
        mvc.perform(warehouse(post("/api/v1/inventory/transfers")).content("""
                        {"from":"SZC1","to":"WAW1","productName":"Rękawice nitrylowe M, 100 szt.","quantity":5,"neededBy":"%s"}
                        """.formatted(neededBy(1))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRANSFER_NOT_INSERTABLE"));
        mvc.perform(warehouse(post("/api/v1/inventory/transfers")).content("""
                        {"from":"SZC1","to":"WAW1","productName":"Rękawice nitrylowe M, 100 szt.","quantity":100000,"neededBy":"%s"}
                        """.formatted(neededBy(5))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRANSFER_INSUFFICIENT_STOCK"));
        mvc.perform(warehouse(post("/api/v1/inventory/transfers")).content("""
                        {"from":"SZC1","to":"WAW1","productName":"Nie ma takiego","quantity":1,"neededBy":"%s"}
                        """.formatted(neededBy(5))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRANSFER_PRODUCT_UNKNOWN"));
        mvc.perform(warehouse(post("/api/v1/inventory/transfers")).content("""
                        {"from":"SZC1","to":"SZC1","productName":"Rękawice nitrylowe M, 100 szt.","quantity":1,"neededBy":"%s"}
                        """.formatted(neededBy(5))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRANSFER_SAME_WAREHOUSE"));
    }

    @Test
    void foreignTenantGets404AndBuyerIsForbidden() throws Exception {
        mvc.perform(as(get("/api/v1/inventory/transfers/{id}", SEED_IN_TRANSIT), MEGA, "WAREHOUSE_SUPERVISOR", "BUY,SELL"))
                .andExpect(status().isNotFound());
        mvc.perform(as(get("/api/v1/inventory/transfers"), MEGA, "WAREHOUSE_SUPERVISOR", "BUY,SELL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id").value(org.hamcrest.Matchers.not(hasItem(SEED_IN_TRANSIT))));
        mvc.perform(buyer(get("/api/v1/inventory/transfers"))).andExpect(status().isForbidden());
    }
}
