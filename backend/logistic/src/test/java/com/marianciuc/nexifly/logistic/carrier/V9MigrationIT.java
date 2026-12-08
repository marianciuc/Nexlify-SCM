package com.marianciuc.nexifly.logistic.carrier;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** V9 (spec §5.4, §6.1): uniqueness per carrier, partner statuses, direct-delivery columns, backfill. */
@Tag("integration")
class V9MigrationIT {

    static final UUID PLATFORM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID PARTNER = UUID.fromString("00000000-0000-0000-0000-000000000030");

    @Test
    @DisplayName("V1 constraint names that V9 drops exist at V8")
    void v1ConstraintNamesAreTheOnesV9Drops() {
        JdbcTemplate jdbc = V9Db.migrated("8");
        List<String> names = jdbc.queryForList("""
                SELECT conname FROM pg_constraint WHERE connamespace = 'logistic'::regnamespace AND contype = 'u'""",
                String.class);
        assertThat(names).contains("vehicles_plate_key", "vehicles_slug_key", "drivers_slug_key", "drivers_email_key",
                "trips_number_key", "shipments_number_key", "transport_documents_number_key");
    }

    @Test
    @DisplayName("samePlateAndEmailInAnotherFleetAllowed")
    void samePlateAndEmailInAnotherFleetAllowed() {
        JdbcTemplate jdbc = V9Db.migrated(null);
        vehicle(jdbc, PLATFORM, "KR 7M201", "kr-7m201");
        vehicle(jdbc, PARTNER, "KR 7M201", "kr-7m201");
        driver(jdbc, PLATFORM, "drv-a", "a@b.pl");
        driver(jdbc, PARTNER, "drv-a", "a@b.pl");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vehicles WHERE plate = 'KR 7M201'", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM drivers WHERE email = 'a@b.pl'", Integer.class)).isEqualTo(2);

        assertThatThrownBy(() -> vehicle(jdbc, PARTNER, "KR 7M201", "kr-7m201-x"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> vehicle(jdbc, PARTNER, "KR 7M202", "kr-7m201"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> driver(jdbc, PARTNER, "drv-b", "a@b.pl")).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> driver(jdbc, PARTNER, "drv-c", "A@B.pl")).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> driver(jdbc, PARTNER, "drv-a", "other@b.pl")).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("tripAndShipmentNumbersUniquePerCarrier")
    void tripAndShipmentNumbersUniquePerCarrier() {
        JdbcTemplate jdbc = V9Db.migrated(null);
        trip(jdbc, PLATFORM, "TR-0001");
        trip(jdbc, PARTNER, "TR-0001");
        shipment(jdbc, PLATFORM, "DST/2026/12/0001", "ORDER", null);
        shipment(jdbc, PARTNER, "DST/2026/12/0001", "ORDER", null);
        assertThatThrownBy(() -> trip(jdbc, PARTNER, "TR-0001")).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> shipment(jdbc, PARTNER, "DST/2026/12/0001", "ORDER", null))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("documentsBackfilledFromTrips")
    void documentsBackfilledFromTrips() {
        JdbcTemplate jdbc = V9Db.migrated("8");
        UUID tripId = trip(jdbc, PLATFORM, "TR-0007");
        jdbc.update("""
                INSERT INTO transport_documents (id, number, kind, trip_id, status) VALUES (?, 'CMR/2026/12/0001', 'CMR', ?, 'ISSUED')""",
                UUID.randomUUID(), tripId);
        jdbc.execute("SELECT 1");
        migrateTo9(jdbc);
        assertThat(jdbc.queryForObject("SELECT carrier_company_id FROM transport_documents", UUID.class)).isEqualTo(PLATFORM);
        assertThat(jdbc.queryForObject("""
                SELECT is_nullable FROM information_schema.columns
                WHERE table_schema = 'logistic' AND table_name = 'transport_documents' AND column_name = 'carrier_company_id'""",
                String.class)).isEqualTo("NO");
        // the same document number may exist in another fleet, not twice in one
        UUID partnerTrip = trip(jdbc, PARTNER, "TW-0001");
        jdbc.update("""
                INSERT INTO transport_documents (id, number, kind, trip_id, status, carrier_company_id)
                VALUES (?, 'CMR/2026/12/0001', 'CMR', ?, 'ISSUED', ?)""", UUID.randomUUID(), partnerTrip, PARTNER);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO transport_documents (id, number, kind, trip_id, status, carrier_company_id)
                VALUES (?, 'CMR/2026/12/0001', 'CMR', ?, 'ISSUED', ?)""", UUID.randomUUID(), partnerTrip, PARTNER))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("directSalesOrderUniqueOnlyForDirect")
    void directSalesOrderUniqueOnlyForDirect() {
        JdbcTemplate jdbc = V9Db.migrated(null);
        UUID salesOrder = UUID.randomUUID();
        shipment(jdbc, PARTNER, "DW/2026/12/0001", "DIRECT", salesOrder);
        assertThatThrownBy(() -> shipment(jdbc, PARTNER, "DW/2026/12/0002", "DIRECT", salesOrder))
                .isInstanceOf(DataIntegrityViolationException.class);
        shipment(jdbc, PARTNER, "DW/2026/12/0003", "ORDER", null);
        shipment(jdbc, PARTNER, "DW/2026/12/0004", "ORDER", null);
    }

    @Test
    @DisplayName("retiredStatusAndInactiveDriverAccepted")
    void retiredStatusAndInactiveDriverAccepted() {
        JdbcTemplate jdbc = V9Db.migrated(null);
        vehicle(jdbc, PARTNER, "KR 1", "kr-1");
        driver(jdbc, PARTNER, "drv-1", "x@y.pl");
        jdbc.update("UPDATE vehicles SET status = 'RETIRED', retired_at = now()");
        jdbc.update("UPDATE drivers SET status = 'INACTIVE', source = 'ACCOUNT'");
        assertThat(jdbc.queryForObject("SELECT status FROM vehicles", String.class)).isEqualTo("RETIRED");
        assertThat(jdbc.queryForObject("SELECT status FROM drivers", String.class)).isEqualTo("INACTIVE");
        assertThatThrownBy(() -> jdbc.update("UPDATE vehicles SET status = 'SOLD'")).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE drivers SET source = 'IMPORT'")).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("selfDeliveryChecks")
    void selfDeliveryChecks() {
        JdbcTemplate jdbc = V9Db.migrated(null);
        settings(jdbc, UUID.randomUUID(), 50, 1);
        assertThatThrownBy(() -> settings(jdbc, UUID.randomUUID(), 4, 1)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> settings(jdbc, UUID.randomUUID(), 301, 1)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> settings(jdbc, UUID.randomUUID(), 50, 15)).isInstanceOf(DataIntegrityViolationException.class);
        settings(jdbc, UUID.randomUUID(), 5, 0);
        settings(jdbc, UUID.randomUUID(), 300, 14);
    }

    // ------------------------------------------------------------------------------------------------ rows

    private static void migrateTo9(JdbcTemplate jdbc) {
        org.flywaydb.core.Flyway.configure().dataSource(jdbc.getDataSource()).schemas("logistic").defaultSchema("logistic")
                .locations("classpath:db/migration").load().migrate();
    }

    private static void vehicle(JdbcTemplate jdbc, UUID carrier, String plate, String slug) {
        jdbc.update("""
                INSERT INTO vehicles (id, slug, carrier_company_id, plate, type_code, description, depot_code)
                VALUES (?, ?, ?, ?, 'VAN_3_5T', 'van', 'KRK')""", UUID.randomUUID(), slug, carrier, plate);
    }

    private static void driver(JdbcTemplate jdbc, UUID carrier, String slug, String email) {
        jdbc.update("""
                INSERT INTO drivers (id, slug, carrier_company_id, name, phone, email) VALUES (?, ?, ?, 'Jan', '+48 500 100 200', ?)""",
                UUID.randomUUID(), slug, carrier, email);
    }

    private static UUID trip(JdbcTemplate jdbc, UUID carrier, String number) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO trips (id, number, carrier_company_id, trip_date, status, plate, vehicle_type_code,
                                   vehicle_description, depot_code)
                VALUES (?, ?, ?, DATE '2026-12-08', 'DRAFT', 'KR 1', 'VAN_3_5T', 'van', 'KRK')""", id, number, carrier);
        return id;
    }

    private static void shipment(JdbcTemplate jdbc, UUID carrier, String number, String kind, UUID salesOrder) {
        jdbc.update("""
                INSERT INTO shipments (id, number, kind, carrier_company_id, sender_name, receiver_name, pickup_lat, pickup_lng,
                                       dropoff_lat, dropoff_lng, window_from, window_to, pool_date, status, sales_order_id)
                VALUES (?, ?, ?, ?, 'S', 'R', 50.0, 19.9, 50.1, 20.0,
                        TIMESTAMPTZ '2026-12-09 08:00+01', TIMESTAMPTZ '2026-12-09 16:00+01', DATE '2026-12-09',
                        'READY_FOR_PLANNING', ?)""", UUID.randomUUID(), number, kind, carrier, salesOrder);
    }

    private static void settings(JdbcTemplate jdbc, UUID carrier, int radius, int leadDays) {
        jdbc.update("""
                INSERT INTO self_delivery_settings (carrier_company_id, depot_code, radius_km, base_price_net, price_per_km_net, lead_days)
                VALUES (?, 'KRK', ?, 100.00, 2.50, ?)""", carrier, radius, leadDays);
    }
}
