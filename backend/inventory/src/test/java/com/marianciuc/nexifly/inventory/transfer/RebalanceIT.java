package com.marianciuc.nexifly.inventory.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class RebalanceIT extends IntegrationTestBase {

    static final String SEED_CHEMPOL = "71000000-0000-0000-0000-000000000001";

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    RebalanceService service;

    /** Own Folia proposal SZC1 → POZ1 (10 units) so accept/reject do not consume the seed rows. */
    private String proposal() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO rebalance_proposals (id, owner_company_id, offer_id, product_name, from_warehouse_id, to_warehouse_id,
                    qty, cover_from, cover_to, benefit_net, transfer_price_net, valid_until, status, created_at)
                VALUES (?, '00000000-0000-0000-0000-000000000020', '30000000-0000-0000-0000-000000000001',
                    'Folia stretch 23 µm, 500 mm, 2,4 kg', '10000000-0000-0000-0000-000000000001',
                    '10000000-0000-0000-0000-000000000003', 10, 30.0, 3.0, 400.00, 150.00, now() + interval '1 hour',
                    'PROPOSED', now())
                """, id);
        return id.toString();
    }

    @Test
    void proposalsMatchTheRebalanceProposalShape() throws Exception {
        mvc.perform(warehouse(get("/api/v1/inventory/rebalance/proposals")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '%s')].productName".formatted(SEED_CHEMPOL))
                        .value(contains("Środek czyszczący ChemPol Pro 5 l")))
                .andExpect(jsonPath("$[?(@.id == '%s')].donor.warehouseCode".formatted(SEED_CHEMPOL)).value(contains("SZC1")))
                .andExpect(jsonPath("$[?(@.id == '%s')].donor.coverDays".formatted(SEED_CHEMPOL)).value(contains(46.0)))
                .andExpect(jsonPath("$[?(@.id == '%s')].donor.onHand".formatted(SEED_CHEMPOL)).value(contains(480)))
                .andExpect(jsonPath("$[?(@.id == '%s')].recipient.warehouseCode".formatted(SEED_CHEMPOL)).value(contains("WAW1")))
                .andExpect(jsonPath("$[?(@.id == '%s')].quantity".formatted(SEED_CHEMPOL)).value(contains(120)))
                .andExpect(jsonPath("$[?(@.id == '%s')].coverAfterDays".formatted(SEED_CHEMPOL)).value(contains(14.0)))
                .andExpect(jsonPath("$[?(@.id == '%s')].benefit".formatted(SEED_CHEMPOL)).value(contains("1386.00")))
                .andExpect(jsonPath("$[?(@.id == '%s')].price".formatted(SEED_CHEMPOL)).value(contains("150.00")))
                .andExpect(jsonPath("$[0].validUntil").isString());
    }

    @Test
    void acceptCreatesAProposedTransferAndIsStaleTheSecondTime() throws Exception {
        String id = proposal();
        mvc.perform(warehouse(post("/api/v1/inventory/rebalance/proposals/{id}/accept", id)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andExpect(jsonPath("$.from").value("SZC1"))
                .andExpect(jsonPath("$.to").value("POZ1"))
                .andExpect(jsonPath("$.quantity").value(10))
                .andExpect(jsonPath("$.price").value("150.00"));
        mvc.perform(warehouse(post("/api/v1/inventory/rebalance/proposals/{id}/accept", id)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROPOSAL_STALE"));
        mvc.perform(warehouse(get("/api/v1/inventory/rebalance/proposals")))
                .andExpect(jsonPath("$[*].id").value(not(hasItem(id))));
    }

    @Test
    void rejectSuppressesTheProposal() throws Exception {
        String id = proposal();
        mvc.perform(warehouse(post("/api/v1/inventory/rebalance/proposals/{id}/reject", id))
                        .content("{\"reason\":\"SEASONAL\",\"comment\":\"Sezon się kończy\"}"))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT suppressed_until > now() + interval '13 days' FROM rebalance_proposals WHERE id = ?::uuid",
                Boolean.class, id)).isTrue();
        mvc.perform(warehouse(post("/api/v1/inventory/rebalance/proposals/{id}/reject", id)).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROPOSAL_STALE"));
        mvc.perform(as(post("/api/v1/inventory/rebalance/proposals/{id}/accept", SEED_CHEMPOL), MEGA,
                        "WAREHOUSE_SUPERVISOR", "BUY,SELL"))
                .andExpect(status().isNotFound());
    }

    @Test
    void thresholdsRoundTripAndValidation() throws Exception {
        mvc.perform(warehouse(get("/api/v1/inventory/rebalance/thresholds")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.minCoverDays").isNumber())
                .andExpect(jsonPath("$.maxCoverDays").isNumber())
                .andExpect(jsonPath("$.targetCoverDays").isNumber())
                .andExpect(jsonPath("$.autoPropose").isBoolean());
        mvc.perform(warehouse(put("/api/v1/inventory/rebalance/thresholds"))
                        .content("{\"minCoverDays\":7,\"maxCoverDays\":21,\"targetCoverDays\":30,\"autoPropose\":true}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("REBALANCE_INVALID_THRESHOLDS"));
        mvc.perform(warehouse(put("/api/v1/inventory/rebalance/thresholds"))
                        .content("{\"minCoverDays\":5,\"maxCoverDays\":30,\"targetCoverDays\":12,\"autoPropose\":false}"))
                .andExpect(status().isNoContent());
        mvc.perform(warehouse(get("/api/v1/inventory/rebalance/thresholds")))
                .andExpect(jsonPath("$.minCoverDays").value(5))
                .andExpect(jsonPath("$.targetCoverDays").value(12))
                .andExpect(jsonPath("$.autoPropose").value(false));
        mvc.perform(warehouse(put("/api/v1/inventory/rebalance/thresholds"))
                        .content("{\"minCoverDays\":7,\"maxCoverDays\":21,\"targetCoverDays\":14,\"autoPropose\":true}"))
                .andExpect(status().isNoContent());
    }

    @Test
    void dailySignalRunsAgainstTheSeed() {
        assertThat(service.generate(AGRO)).isGreaterThanOrEqualTo(0);
    }
}
