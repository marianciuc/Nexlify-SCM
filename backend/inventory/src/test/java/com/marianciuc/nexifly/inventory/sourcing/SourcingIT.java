package com.marianciuc.nexifly.inventory.sourcing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.saga.ReservationService;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.GeoPoint;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.Line;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.PreferredAllocation;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.ReserveStock;

/**
 * BL-57 / T-SRC-01 (inventory): {@code POST /catalog/pricing/quote} returns sourcing options (single warehouse
 * first, nearest to the drop-off), and {@code ReserveStock.preferredAllocation} reserves in the chosen warehouse
 * even when ADR-012 alone would pick another one; an unsatisfiable preference falls back to ADR-012.
 */
class SourcingIT extends IntegrationTestBase {

    static final UUID MASTER = UUID.fromString("20000000-0000-0000-0000-000000000001");

    @Autowired
    ReservationService reservations;
    @Autowired
    JdbcTemplate jdbc;

    UUID seller;
    UUID szc;
    UUID poz;
    UUID glue;
    UUID grout;

    @BeforeEach
    void seller() {
        seller = UUID.randomUUID();
        szc = UUID.randomUUID();
        poz = UUID.randomUUID();
        glue = UUID.randomUUID();
        grout = UUID.randomUUID();
        jdbc.update("INSERT INTO warehouses (id, owner_company_id, code, name, lat, lng) VALUES (?, ?, 'SZC1', 'Szczecin', 53.4106, 14.5853)", szc, seller);
        jdbc.update("INSERT INTO warehouses (id, owner_company_id, code, name, lat, lng) VALUES (?, ?, 'POZ1', 'Poznań', 52.4421, 16.9423)", poz, seller);
        for (UUID[] o : new UUID[][] {{glue}, {grout}}) {
            jdbc.update("""
                    INSERT INTO offers (id, master_product_id, seller_company_id, sku, status, net_price, unit_cost, tiers)
                    VALUES (?, ?, ?, ?, 'ACTIVE', 17.90, 14.80, '[{"minQty":1,"unitPrice":17.90}]')""",
                    o[0], MASTER, seller, "S-" + o[0].toString().substring(0, 8));
        }
        batch(glue, szc, 500);
        batch(glue, poz, 200);
        batch(grout, poz, 60);
    }

    void batch(UUID offer, UUID wh, int qty) {
        jdbc.update("""
                INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, received_at, received, on_hand, unit_cost)
                VALUES (?, ?, ?, ?, ?, now(), ?, ?, 14.80)""", UUID.randomUUID(), seller, offer, wh,
                "B-" + UUID.randomUUID().toString().substring(0, 6), qty, qty);
    }

    @Test
    void quoteReturnsSingleWarehouseOptionFirst() throws Exception {
        // drop-off Gorzów Wlkp. (52.73, 15.24): SZC1 ≈ 89 km, POZ1 ≈ 130 km
        String body = """
                {"lines":[{"offerId":"%s","qty":120},{"offerId":"%s","qty":40}],"dropOff":{"lat":52.7368,"lon":15.2288}}
                """.formatted(glue, grout);
        mvc.perform(buyer(post("/api/v1/catalog/pricing/quote")).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sellers[0].sellerCompanyId").value(seller.toString()))
                .andExpect(jsonPath("$.sellers[0].sourcingOptions.length()").value(1))
                .andExpect(jsonPath("$.sellers[0].sourcingOptions[0].singleWarehouse").value(true))
                .andExpect(jsonPath("$.sellers[0].sourcingOptions[0].warehouses[0].code").value("POZ1"))
                .andExpect(jsonPath("$.sellers[0].sourcingOptions[0].allocation.length()").value(2))
                .andExpect(jsonPath("$.sellers[0].shortages.length()").value(0));

        // glue only: both warehouses cover → two single-warehouse options, nearest (SZC1) first
        mvc.perform(buyer(post("/api/v1/catalog/pricing/quote")).content("""
                        {"lines":[{"offerId":"%s","qty":120}],"dropOff":{"lat":52.7368,"lon":15.2288}}
                        """.formatted(glue)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sellers[0].sourcingOptions.length()").value(2))
                .andExpect(jsonPath("$.sellers[0].sourcingOptions[0].warehouses[0].code").value("SZC1"))
                .andExpect(jsonPath("$.sellers[0].sourcingOptions[1].warehouses[0].code").value("POZ1"));
    }

    @Test
    void reservationHonoursPreferredAllocationOverNearestWarehouse() {
        UUID orderId = UUID.randomUUID();
        // ADR-012 alone would take SZC1 (nearest to Gorzów, covers 120); orders chose POZ1
        reservations.reserve(new ReserveStock(orderId, "ZAM/SRC/1", seller, BALTYK,
                List.of(new Line(glue, null, null, 120)), new GeoPoint(52.7368, 15.2288),
                Instant.now().plusSeconds(3600), List.of(new PreferredAllocation(poz, glue, 120))));

        assertThat(jdbc.queryForList("""
                SELECT rl.warehouse_id FROM reservation_lines rl JOIN reservations r ON r.id = rl.reservation_id
                WHERE r.order_id = ?""", UUID.class, orderId)).containsOnly(poz);
    }

    @Test
    void unsatisfiablePreferenceFallsBackToDefaultRule() {
        UUID orderId = UUID.randomUUID();
        reservations.reserve(new ReserveStock(orderId, "ZAM/SRC/2", seller, BALTYK,
                List.of(new Line(glue, null, null, 300)), new GeoPoint(52.7368, 15.2288),
                Instant.now().plusSeconds(3600), List.of(new PreferredAllocation(poz, glue, 300))));

        assertThat(jdbc.queryForList("""
                SELECT rl.warehouse_id FROM reservation_lines rl JOIN reservations r ON r.id = rl.reservation_id
                WHERE r.order_id = ?""", UUID.class, orderId)).containsOnly(szc);
    }
}
