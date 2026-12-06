package com.marianciuc.nexifly.inventory.product;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * V13 on a database that already holds the demo data (schema at V12 + seeds V900..V911): stock, value and movement
 * counts must not change, every offer gets a product with its id, stock FKs move to products, market FKs stay on
 * offers. Plain Flyway + Testcontainers, no Spring context.
 */
@Tag("integration")
class ProductMigrationTest {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static JdbcTemplate jdbc;
    static List<String> before;

    @BeforeAll
    static void migrate() throws IOException, SQLException {
        POSTGRES.start();
        String url = POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=inventory";
        DataSource ds = new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(ds);

        // Phase A: schema up to V12
        flyway(ds, "12");

        // Phase B: the local seeds, in version order, on the same connection settings
        Resource[] seeds = new PathMatchingResourcePatternResolver().getResources("classpath:db/seed/V9*.sql");
        Arrays.sort(seeds, Comparator.comparing(Resource::getFilename));
        assertThat(seeds).hasSize(12);
        try (Connection c = ds.getConnection()) {
            c.setAutoCommit(false); // like Flyway: one transaction per script (V903 uses ON COMMIT DROP)
            for (Resource seed : seeds) {
                ScriptUtils.executeSqlScript(c, seed);
                c.commit();
            }
        }
        before = snapshot();
        assertThat(before).isNotEmpty();

        // Phase C: V13 and later
        flyway(ds, null);
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    static void flyway(DataSource ds, String target) {
        var config = Flyway.configure().dataSource(ds)
                .locations("classpath:db/migration", "classpath:db/commons")
                .schemas("inventory").defaultSchema("inventory").createSchemas(true);
        if (target != null) {
            config.target(target);
        }
        config.load().migrate();
    }

    @Test
    void stockValueAndMovementsAreUnchanged() {
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    void everyOfferHasItsProduct() {
        assertThat(count("products")).isEqualTo(count("offers")).isPositive();
        assertThat(scalar("""
                SELECT count(*) FROM offers o JOIN products p ON p.id = o.id
                WHERE p.company_id <> o.seller_company_id OR p.sku <> o.sku""")).isZero();
        assertThat(scalar("SELECT count(*) FROM products WHERE base_unit NOT IN (SELECT code FROM units)")).isZero();
        assertThat(scalar("SELECT count(*) FROM units")).isEqualTo(11);
    }

    @Test
    void stockForeignKeysMovedToProductsAndMarketOnesStayOnOffers() {
        for (String table : List.of("stock_levels", "batches", "stock_document_lines", "stock_transfers",
                "rebalance_proposals", "fulfilment_lines")) {
            assertThat(fkTarget(table, "offer_id")).as(table).isEqualTo("products");
        }
        for (String table : List.of("offer_price_history", "price_list_items", "price_contract_lines",
                "offer_margin_overrides", "product_proposals")) {
            assertThat(fkTarget(table, "offer_id")).as(table).isEqualTo("offers");
        }
        assertThat(fkTarget("offers", "id")).isEqualTo("products");
    }

    @Test
    void offerInsertedAfterV13GetsItsProduct() {
        UUID id = UUID.randomUUID();
        UUID master = UUID.randomUUID();
        String category = jdbc.queryForObject("SELECT id FROM categories ORDER BY id LIMIT 1", String.class);
        jdbc.update("""
                INSERT INTO master_products (id, name, name_normalized, gtin, brand, category_id, status)
                VALUES (?, 'Trigger test', 'trigger test', NULL, 'Marka', ?, 'ACTIVE')""", master, category);
        jdbc.update("""
                INSERT INTO offers (id, master_product_id, seller_company_id, sku, status, unit, net_price, unit_cost)
                VALUES (?, ?, ?, 'TRG-1', 'ACTIVE', 'kg', 10.00, 3.5)""", id, master, UUID.randomUUID());
        assertThat(jdbc.queryForMap("SELECT name, brand, base_unit, unit_cost, status FROM products WHERE id = ?", id))
                .containsEntry("name", "Trigger test").containsEntry("brand", "Marka")
                .containsEntry("base_unit", "kg").containsEntry("status", "ACTIVE");
    }

    @Test
    void unitTextMapsToDictionaryCodeOrPiece() {
        assertThat(jdbc.queryForObject("SELECT product_unit_code('worek')", String.class)).isEqualTo("szt");
        assertThat(jdbc.queryForObject("SELECT product_unit_code(' Opak. ')", String.class)).isEqualTo("opak");
    }

    static List<String> snapshot() {
        List<String> rows = jdbc.queryForList("""
                SELECT warehouse_id || '|' || offer_id || '|' || sum(on_hand) || '|' || sum(on_hand * unit_cost)
                FROM batches GROUP BY warehouse_id, offer_id""", String.class);
        rows.addAll(jdbc.queryForList("""
                SELECT 'mv|' || b.offer_id || '|' || count(*)
                FROM batch_movements m JOIN batches b ON b.id = m.batch_id GROUP BY b.offer_id""", String.class));
        return rows.stream().sorted().toList();
    }

    static long count(String table) {
        return scalar("SELECT count(*) FROM " + table);
    }

    static long scalar(String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }

    static String fkTarget(String table, String column) {
        return jdbc.queryForObject("""
                SELECT t.relname FROM pg_constraint c
                JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY (c.conkey)
                JOIN pg_class t ON t.oid = c.confrelid
                WHERE c.contype = 'f' AND c.conrelid = to_regclass(?) AND a.attname = ?
                  AND t.relname IN ('offers', 'products')""", String.class, "inventory." + table, column);
    }
}
