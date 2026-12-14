package com.marianciuc.nexifly.inventory.location;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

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
 * V14 in both orders: on the stand (seeds were applied before it, out of order) and on a fresh database (seeds run
 * after it and are translated by the triggers). Plain Flyway + Testcontainers, no Spring context.
 */
@Tag("integration")
class LocationMigrationTest {

    static final PostgreSQLContainer STAND = new PostgreSQLContainer("postgres:16-alpine");
    static final PostgreSQLContainer FRESH = new PostgreSQLContainer("postgres:16-alpine");

    static JdbcTemplate stand;
    static JdbcTemplate fresh;
    /** batch id -> legacy location text, and the stock figures, captured right before V14 on the stand. */
    static Map<UUID, String> oldText;
    static List<String> stockBefore;
    static List<String> stockAfter;
    static UUID blankBatch;

    @BeforeAll
    static void migrate() throws IOException, SQLException {
        STAND.start();
        DataSource standDs = ds(STAND);
        stand = new JdbcTemplate(standDs);
        flyway(standDs, "12");
        seeds(standDs, false);
        flyway(standDs, "13");
        seeds(standDs, true);
        blankBatch = blankLocationBatch(stand);
        oldText = stand.query("SELECT id, location FROM batches", rs -> {
            Map<UUID, String> m = new java.util.HashMap<>();
            while (rs.next()) {
                m.put(rs.getObject("id", UUID.class), rs.getString("location"));
            }
            return m;
        });
        stockBefore = stock(stand);
        assertThat(stockBefore).isNotEmpty();
        flyway(standDs, null);
        stockAfter = stock(stand);

        FRESH.start();
        DataSource freshDs = ds(FRESH);
        fresh = new JdbcTemplate(freshDs);
        flyway(freshDs, null);
        seeds(freshDs, false);
        seeds(freshDs, true);
    }

    @AfterAll
    static void stop() {
        STAND.stop();
        FRESH.stop();
    }

    static DataSource ds(PostgreSQLContainer c) {
        String url = c.getJdbcUrl() + (c.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=inventory";
        return new DriverManagerDataSource(url, c.getUsername(), c.getPassword());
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

    /** V900..V911 ({@code resync = false}) or V912 alone ({@code true}; it needs products, i.e. V13). */
    static void seeds(DataSource ds, boolean resync) throws IOException, SQLException {
        Resource[] all = new PathMatchingResourcePatternResolver().getResources("classpath:db/seed/V9*.sql");
        Arrays.sort(all, Comparator.comparing(Resource::getFilename));
        assertThat(all).hasSize(20);
        try (Connection c = ds.getConnection()) {
            c.setAutoCommit(false);
            for (Resource seed : all) {
                if ((seed.getFilename().startsWith("V914") || seed.getFilename().startsWith("V915")
                        || seed.getFilename().startsWith("V916")
                        || seed.getFilename().startsWith("V917")
                        || seed.getFilename().startsWith("V918")
                        || seed.getFilename().startsWith("V919"))) {
                    continue; // direct sales demo data: needs the V24..V29 tables, irrelevant to the V14 scenario
                }
                boolean isResync = seed.getFilename().startsWith("V912") || seed.getFilename().startsWith("V913");
                if (seed.getFilename().startsWith("V913") && !hasV19(c)) {
                    continue; // backfill of the V19 columns: only once V19 is applied
                }
                if (isResync == resync) {
                    ScriptUtils.executeSqlScript(c, seed);
                    c.commit();
                }
            }
        }
    }

    private static boolean hasV19(Connection c) throws SQLException {
        try (var st = c.createStatement(); var rs = st.executeQuery("""
                SELECT 1 FROM information_schema.columns WHERE table_schema = 'inventory'
                  AND table_name = 'stocktake_lines' AND column_name = 'product_id'""")) {
            return rs.next();
        }
    }

    /** A batch whose legacy text is blank, inserted on the stand before V14. */
    static UUID blankLocationBatch(JdbcTemplate jdbc) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, received_at, location,
                                     received, on_hand, unit_cost)
                SELECT ?, seller_company_id, offer_id, warehouse_id, 'BLANK-1', received_at, '', 2, 2, unit_cost
                FROM batches ORDER BY id LIMIT 1""", id);
        return id;
    }

    static List<String> stock(JdbcTemplate jdbc) {
        List<String> out = jdbc.queryForList("""
                SELECT id || '|' || offer_id || '|' || warehouse_id || '|' || on_hand || '|' || reserved || '|' || blocked
                       || '|' || unit_cost || '|' || status FROM batches ORDER BY id""", String.class);
        out.add("movements=" + jdbc.queryForObject("SELECT count(*) FROM batch_movements", Long.class));
        out.add("levels=" + jdbc.queryForObject("SELECT count(*) FROM stock_levels", Long.class));
        return out;
    }

    // ------------------------------------------------------------------ stand order

    @Test
    void standStockIsUnchanged() {
        assertThat(stockAfter).isEqualTo(stockBefore);
    }

    @Test
    void standEveryBatchKeepsItsPlace() {
        assertThat(oldText).hasSizeGreaterThan(10);
        for (Map.Entry<UUID, String> e : oldText.entrySet()) {
            String code = stand.queryForObject("""
                    SELECT c.code FROM batches b JOIN warehouse_locations c ON c.id = b.location_id WHERE b.id = ?""",
                    String.class, e.getKey());
            assertThat(code).isEqualTo(e.getValue().isBlank() ? "PRZYJĘCIA" : e.getValue());
        }
        assertThat(oldText.get(blankBatch)).isEmpty();
        assertThat(stand.queryForObject("""
                SELECT z.code || '/' || z.kind FROM batches b JOIN warehouse_locations c ON c.id = b.location_id
                JOIN warehouse_zones z ON z.id = c.zone_id WHERE b.id = ?""", String.class, blankBatch))
                .isEqualTo("PRZYJĘCIA/RECEIVING");
    }

    @Test
    void standZoneComesFromThePrefix() {
        assertThat(zoneOf(stand, "A-08-03")).isEqualTo("A");
        assertThat(oldText.values()).contains("A-08-03");
        assertThat(stand.queryForObject("""
                SELECT count(*) FROM batches b JOIN warehouse_locations c ON c.id = b.location_id
                JOIN warehouse_zones z ON z.id = c.zone_id
                WHERE b.location <> '' AND b.location LIKE '%-%' AND z.code <> split_part(b.location, '-', 1)""",
                Integer.class)).isZero();
    }

    @Test
    void standWarehousesHaveOneDefaultAndTheirLegacyZones() {
        assertWarehouses(stand);
    }

    @Test
    void standKeepsTheDeadColumns() {
        assertThat(stand.queryForObject("""
                SELECT count(*) FROM information_schema.columns WHERE table_schema = 'inventory'
                AND ((table_name = 'batches' AND column_name = 'location')
                  OR (table_name = 'warehouses' AND column_name = 'zones'))""", Integer.class)).isEqualTo(2);
    }

    // ------------------------------------------------------------------ fresh order

    @Test
    void freshSeedsAreTranslatedByTheTriggers() {
        assertThat(fresh.queryForObject("SELECT count(*) FROM batches", Integer.class)).isGreaterThan(10);
        assertThat(fresh.queryForObject("SELECT count(*) FROM batches WHERE location_id IS NULL", Integer.class)).isZero();
        assertThat(fresh.queryForObject("""
                SELECT count(*) FROM batches b JOIN warehouse_locations c ON c.id = b.location_id
                WHERE c.code <> CASE WHEN b.location = '' THEN 'PRZYJĘCIA' ELSE b.location END""", Integer.class)).isZero();
        assertThat(zoneOf(fresh, "A-08-03")).isEqualTo("A");
        assertWarehouses(fresh);
    }

    // ------------------------------------------------------------------ triggers after the migration

    @Test
    void triggersFillNewRows() {
        for (JdbcTemplate db : List.of(stand, fresh)) {
            UUID wh = UUID.randomUUID();
            db.update("INSERT INTO warehouses (id, owner_company_id, code, name, zones) VALUES (?, ?, 'TRG', 'Trigger', 'Regały, Plac')",
                    wh, UUID.randomUUID());
            assertThat(db.queryForObject("SELECT count(*) FROM warehouse_locations WHERE warehouse_id = ? AND is_default",
                    Integer.class, wh)).isEqualTo(1);
            assertThat(db.queryForList("SELECT code FROM warehouse_zones WHERE warehouse_id = ? ORDER BY code",
                    String.class, wh)).containsExactly("PRZYJĘCIA", "Plac", "Regały");
            UUID offer = db.queryForObject("SELECT offer_id FROM batches LIMIT 1", UUID.class);
            UUID seller = db.queryForObject("SELECT seller_company_id FROM batches LIMIT 1", UUID.class);
            for (String[] c : new String[][] {{"T1", ""}, {"T2", "Z-1-2"}, {"T3", "Z-9"}, {"T4", "PRZYJĘCIA"}}) {
                db.update("""
                        INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, received_at, location,
                                             received, on_hand, unit_cost)
                        VALUES (?, ?, ?, ?, ?, now(), ?, 1, 1, 1.00)""", UUID.randomUUID(), seller, offer, wh, c[0], c[1]);
            }
            Map<String, String> placed = db.query("""
                    SELECT b.batch_no, c.code || '@' || z.code AS v FROM batches b
                    JOIN warehouse_locations c ON c.id = b.location_id JOIN warehouse_zones z ON z.id = c.zone_id
                    WHERE b.warehouse_id = ?""", rs -> {
                Map<String, String> m = new java.util.HashMap<>();
                while (rs.next()) {
                    m.put(rs.getString(1), rs.getString(2));
                }
                return m;
            }, wh);
            assertThat(placed).containsEntry("T1", "PRZYJĘCIA@PRZYJĘCIA").containsEntry("T2", "Z-1-2@Z")
                    .containsEntry("T3", "Z-9@Z").containsEntry("T4", "PRZYJĘCIA@PRZYJĘCIA");
            assertThat(db.queryForObject("SELECT count(*) FROM warehouse_locations WHERE warehouse_id = ? AND code = 'Z-1-2'",
                    Integer.class, wh)).isEqualTo(1);
        }
    }

    // ------------------------------------------------------------------ helpers

    static String zoneOf(JdbcTemplate db, String locationCode) {
        return db.queryForList("""
                SELECT z.code FROM warehouse_locations c JOIN warehouse_zones z ON z.id = c.zone_id
                WHERE c.code = ? LIMIT 1""", String.class, locationCode).stream().findFirst().orElseThrow();
    }

    static void assertWarehouses(JdbcTemplate db) {
        List<Map<String, Object>> whs = db.queryForList("SELECT id, zones FROM warehouses");
        assertThat(whs).hasSizeGreaterThanOrEqualTo(7);
        for (Map<String, Object> w : whs) {
            UUID id = (UUID) w.get("id");
            assertThat(db.queryForObject("""
                    SELECT count(*) FROM warehouse_locations WHERE warehouse_id = ? AND is_default AND code = 'PRZYJĘCIA'""",
                    Integer.class, id)).as("default of " + id).isEqualTo(1);
            assertThat(db.queryForObject("""
                    SELECT z.kind FROM warehouse_locations c JOIN warehouse_zones z ON z.id = c.zone_id
                    WHERE c.warehouse_id = ? AND c.is_default""", String.class, id)).isEqualTo("RECEIVING");
            List<String> codes = db.queryForList("SELECT code FROM warehouse_zones WHERE warehouse_id = ?", String.class, id);
            for (String entry : Arrays.stream(((String) w.get("zones")).split(",")).map(String::trim)
                    .filter(s -> !s.isEmpty()).collect(Collectors.toList())) {
                assertThat(codes).as("zone " + entry + " of " + id).contains(entry);
            }
        }
    }
}
