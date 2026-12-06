package com.marianciuc.nexifly.inventory.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.inventory.IntegrationTestBase;

/** Stock-path reads of products and the receipt lock, on the real schema. */
class ProductReadsIT extends IntegrationTestBase {

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ProductReads reads;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    EntityManager em;

    UUID product(UUID company, String sku, String status, String unit, String weight) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO products (id, company_id, sku, name, base_unit, weight_kg, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?::numeric, ?, now(), now())""", id, company, sku, "Produkt " + sku, unit,
                weight, status);
        return id;
    }

    @Test
    void namesWeightsAndUnitLabels() {
        UUID company = UUID.randomUUID();
        UUID kg = product(company, "K-1", "ACTIVE", "kg", "1.250");
        UUID plain = product(company, "K-2", "ACTIVE", "szt", "0");
        UUID offered = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO offers (id, master_product_id, seller_company_id, sku, status, net_price, unit, tiers)
                VALUES (?, '20000000-0000-0000-0000-000000000001', ?, 'K-3', 'ACTIVE', 10.00, 'karton', '[]')""",
                offered, company);
        List<UUID> ids = List.of(kg, plain, offered);

        assertThat(reads.names(ids)).containsEntry(kg, "Produkt K-1").containsEntry(plain, "Produkt K-2")
                .hasSize(3);
        assertThat(reads.unitWeights(ids).get(kg)).isEqualByComparingTo("1.25");
        assertThat(reads.unitLabels(ids)).containsEntry(kg, "kg").containsEntry(plain, "szt.")
                .containsEntry(offered, "karton");
        assertThat(reads.names(List.of())).isEmpty();
    }

    @Test
    void receiptLockAcceptsOnlyActiveProductsOfTheCompany() {
        UUID company = UUID.randomUUID();
        UUID active = product(company, "L-1", "ACTIVE", "szt", "0");
        UUID archived = product(company, "L-2", "ARCHIVED", "szt", "0");
        tx.executeWithoutResult(t -> ProductLock.forReceipt(em, company, active));
        assertThatThrownBy(() -> tx.executeWithoutResult(t -> ProductLock.forReceipt(em, company, archived)))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> tx.executeWithoutResult(t -> ProductLock.forReceipt(em, UUID.randomUUID(), active)))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> tx.executeWithoutResult(t -> ProductLock.forReceipt(em, company, UUID.randomUUID())))
                .isInstanceOf(NotFoundException.class);
    }
}
