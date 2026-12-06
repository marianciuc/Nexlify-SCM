package com.marianciuc.nexifly.inventory.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;

/**
 * Vault note 33 §3 / §7: packaging lives on the master product (V10 migration + V910 seed backfill), the offer
 * endpoint is a compatibility facade, offers mirror the master packaging, RBAC of {@code PUT
 * /catalog/products/{id}/packaging}.
 */
class MasterPackagingIT extends IntegrationTestBase {

    static final String FS23_MASTER = "20000000-0000-0000-0000-000000000001";

    @Autowired
    JdbcTemplate jdbc;

    UUID master(UUID createdBy, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO master_products (id, name, name_normalized, category_id, status, weight_kg, created_by_company)
                VALUES (?, ?, ?, 'packaging-foils', ?, 0.4, ?)""", id, "Folia IT " + id, "folia it " + id, status, createdBy);
        return id;
    }

    UUID offer(UUID master, UUID seller) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO offers (id, master_product_id, seller_company_id, sku, status, net_price, unit_cost, tiers)
                VALUES (?, ?, ?, ?, 'ACTIVE', 20.00, 10.00, '[]')""", id, master, seller, "P-" + id.toString().substring(0, 8));
        return id;
    }

    long outbox(UUID aggregateId) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id = ? AND event_type = 'ProductLogisticsProfileChanged'",
                Long.class, aggregateId);
    }

    static final String BODY = "{\"unitsPerCarton\":12,\"cartonsPerPallet\":30,\"grossWeightKg\":\"4.8\",\"dimensionsMm\":\"400 × 300 × 200\"}";

    @Test
    @DisplayName("Migration: seeded packaging moved to the master product, every offer mirrors it")
    void seededPackagingWasMigrated() throws Exception {
        mvc.perform(buyer(get("/api/v1/catalog/products/{id}/packaging", FS23_MASTER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.defined").value(true))
                .andExpect(jsonPath("$.editable").value(false))
                .andExpect(jsonPath("$.unitsPerCarton").value(6))
                .andExpect(jsonPath("$.cartonsPerPallet").value(40))
                .andExpect(jsonPath("$.levels.length()").value(3))
                .andExpect(jsonPath("$.levels[0].level").value("UNIT"))
                .andExpect(jsonPath("$.levels[2].level").value("PALLET"));
        Long orphans = jdbc.queryForObject("""
                SELECT count(*) FROM offers o JOIN product_packaging c ON c.master_product_id = o.master_product_id AND c.level = 'CARTON'
                WHERE (o.units_per_carton <> c.units_per_level OR o.gross_weight_kg <> c.gross_weight_kg)
                  AND o.created_at < now() - interval '1 hour'""", Long.class);
        assertThat(orphans).isZero();
        Long withoutPackaging = jdbc.queryForObject("""
                SELECT count(DISTINCT o.master_product_id) FROM offers o
                WHERE NOT EXISTS (SELECT 1 FROM product_packaging p WHERE p.master_product_id = o.master_product_id)
                  AND o.created_at < now() - interval '1 hour'""", Long.class);
        assertThat(withoutPackaging).isZero();
        mvc.perform(buyer(get("/api/v1/catalog/products/{id}/packaging", UUID.randomUUID()))).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("Master packaging is written into the product row of every offer in the same transaction")
    void packagingMirrorsIntoTheProductRow() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID m = master(tenant, "PROVISIONAL");
        UUID mine = offer(m, tenant);
        UUID theirs = offer(m, other);
        mvc.perform(as(put("/api/v1/seller/offers/{id}/packaging", mine), tenant, "SALES_MANAGER", "SELL")
                        .content("{\"moq\":6,\"multiple\":6,\"packaging\":" + BODY + "}"))
                .andExpect(status().isOk());
        for (UUID id : List.of(mine, theirs)) {
            Map<String, Object> product = jdbc.queryForMap("SELECT gross_weight_kg, dimensions_mm FROM products WHERE id = ?", id);
            Map<String, Object> offer = jdbc.queryForMap("SELECT gross_weight_kg, dimensions_mm FROM offers WHERE id = ?", id);
            assertThat(product.get("dimensions_mm")).isEqualTo("400 × 300 × 200").isEqualTo(offer.get("dimensions_mm"));
            assertThat((java.math.BigDecimal) product.get("gross_weight_kg")).isEqualByComparingTo("4.8")
                    .isEqualByComparingTo((java.math.BigDecimal) offer.get("gross_weight_kg"));
        }
    }

    @Test
    @DisplayName("Seller of an own PROVISIONAL product writes the master packaging via the offer facade; offers are synced")
    void provisionalOwnerWritesViaOfferFacade() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID m = master(tenant, "PROVISIONAL");
        UUID mine = offer(m, tenant);
        UUID theirs = offer(m, other);
        mvc.perform(as(get("/api/v1/seller/offers/{id}", mine), tenant, "SALES_MANAGER", "SELL"))
                .andExpect(jsonPath("$.packagingEditable").value(true));
        mvc.perform(as(put("/api/v1/seller/offers/{id}/packaging", mine), tenant, "SALES_MANAGER", "SELL")
                        .content("{\"moq\":6,\"multiple\":6,\"packaging\":" + BODY + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.moq").value(6));
        mvc.perform(as(get("/api/v1/catalog/products/{id}/packaging", m), tenant, "SALES_MANAGER", "SELL"))
                .andExpect(jsonPath("$.unitsPerCarton").value(12))
                .andExpect(jsonPath("$.grossWeightKg").value("4.80"))
                .andExpect(jsonPath("$.levels[0].grossWeightKg").value("0.40"))
                .andExpect(jsonPath("$.levels[2].grossWeightKg").value("144.00"))
                .andExpect(jsonPath("$.editable").value(true));
        Map<String, Object> mirror = jdbc.queryForMap("SELECT units_per_carton, cartons_per_pallet, dimensions_mm FROM offers WHERE id = ?", theirs);
        assertThat(mirror).containsEntry("units_per_carton", 12).containsEntry("cartons_per_pallet", 30)
                .containsEntry("dimensions_mm", "400 × 300 × 200");
        assertThat(outbox(mine)).isEqualTo(1);
        assertThat(outbox(theirs)).isEqualTo(1);
        // identical packaging again: no master write, one more profile event for the offer (MOQ may have changed)
        mvc.perform(as(put("/api/v1/seller/offers/{id}/packaging", mine), tenant, "SALES_MANAGER", "SELL")
                        .content("{\"moq\":12,\"multiple\":6,\"packaging\":" + BODY + "}"))
                .andExpect(status().isOk());
        assertThat(outbox(mine)).isEqualTo(2);
        assertThat(outbox(theirs)).isEqualTo(1);
        // the other seller of the product may not change it
        mvc.perform(as(put("/api/v1/catalog/products/{id}/packaging", m), other, "SALES_MANAGER", "SELL")
                        .content(BODY.replace("12", "24")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PACKAGING_MASTER_LOCKED"));
    }

    @Test
    @DisplayName("First seller fills an empty profile; moderator may always change it; buyer / warehouse roles 403")
    void firstFillModeratorAndRoles() throws Exception {
        UUID seller = UUID.randomUUID();
        UUID m = master(UUID.randomUUID(), "ACTIVE");
        offer(m, seller);
        mvc.perform(as(get("/api/v1/catalog/products/{id}/packaging", m), seller, "COMPANY_ADMIN", "SELL"))
                .andExpect(jsonPath("$.defined").value(false))
                .andExpect(jsonPath("$.editable").value(true));
        mvc.perform(as(put("/api/v1/catalog/products/{id}/packaging", m), UUID.randomUUID(), "SALES_MANAGER", "SELL")
                        .content(BODY))
                .andExpect(status().isForbidden());
        mvc.perform(as(put("/api/v1/catalog/products/{id}/packaging", m), seller, "COMPANY_ADMIN", "SELL").content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.defined").value(true))
                .andExpect(jsonPath("$.editable").value(false));
        mvc.perform(as(put("/api/v1/catalog/products/{id}/packaging", m), seller, "COMPANY_ADMIN", "SELL").content(BODY))
                .andExpect(status().isForbidden());
        mvc.perform(moderator(put("/api/v1/catalog/products/{id}/packaging", m))
                        .content("{\"unitsPerCarton\":10,\"cartonsPerPallet\":50,\"grossWeightKg\":\"4\",\"stackable\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unitsPerCarton").value(10))
                .andExpect(jsonPath("$.levels[1].stackable").value(false))
                .andExpect(jsonPath("$.editable").value(true));
        mvc.perform(moderator(put("/api/v1/catalog/products/{id}/packaging", m)).content("{\"unitsPerCarton\":0,\"cartonsPerPallet\":1,\"grossWeightKg\":\"1\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PACKAGING_INVALID"));
        for (var req : List.of(buyer(put("/api/v1/catalog/products/{id}/packaging", m)),
                warehouse(put("/api/v1/catalog/products/{id}/packaging", m)))) {
            mvc.perform(req.content(BODY)).andExpect(status().isForbidden());
        }
    }
}
