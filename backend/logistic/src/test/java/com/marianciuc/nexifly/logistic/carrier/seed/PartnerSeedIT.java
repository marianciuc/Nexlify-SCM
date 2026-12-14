package com.marianciuc.nexifly.logistic.carrier.seed;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.carrier.CarrierKind;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.carrier.V9Db;
import com.marianciuc.nexifly.logistic.common.CarrierNumbers;
import com.marianciuc.nexifly.logistic.common.NumberSequences;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Demo seed of the partner fleet (WS-6 task 15): Mega-Trade's Kraków depot, vans, account drivers, self-delivery
 * settings and one delivered direct sale; the platform seed rows stay as they were.
 */
@Tag("integration")
class PartnerSeedIT {

    private static final UUID PLATFORM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID PARTNER = UUID.fromString("00000000-0000-0000-0000-000000000030");

    @Test
    @DisplayName("seedAppliesTwiceWithoutChange")
    void seedAppliesTwiceWithoutChange() {
        Flyway flyway = V9Db.seeded();
        JdbcTemplate jdbc = jdbc(flyway);
        Map<String, String> first = snapshot(jdbc);
        assertThat(first.get("vehicles")).isNotNull();

        // a changed seed file is re-applied by Flyway (repeatable migration): force that with a zero checksum
        jdbc.update("UPDATE flyway_schema_history SET checksum = 0 WHERE script LIKE 'R__%'");
        flyway.migrate();

        assertThat(snapshot(jdbc)).isEqualTo(first);
    }

    @Test
    @DisplayName("partnerRowsOnlyOnMegaTrade")
    void partnerRowsOnlyOnMegaTrade() {
        JdbcTemplate jdbc = jdbc(V9Db.seeded());
        for (String table : List.of("depots", "vehicles", "drivers", "trips", "shipments", "fleet_audit")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE id::text LIKE 'e6%'", Integer.class))
                    .as("e6 rows in " + table).isPositive();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE id::text LIKE 'e6%' AND carrier_company_id <> ?",
                    Integer.class, PARTNER)).as("foreign e6 rows in " + table).isZero();
        }
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM trip_stops s JOIN trips t ON t.id = s.trip_id
                WHERE s.id::text LIKE 'e6%' AND t.carrier_company_id <> ?""", Integer.class, PARTNER)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM shipment_handling_units h JOIN shipments s ON s.id = h.shipment_id
                WHERE s.id::text LIKE 'e6%' AND s.carrier_company_id <> ?""", Integer.class, PARTNER)).isZero();
        // everything the partner owns sits on e6 ids
        assertThat(jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM vehicles WHERE carrier_company_id = ? AND id::text NOT LIKE 'e6%')
                     + (SELECT count(*) FROM drivers WHERE carrier_company_id = ? AND id::text NOT LIKE 'e6%')
                     + (SELECT count(*) FROM trips WHERE carrier_company_id = ? AND id::text NOT LIKE 'e6%')
                     + (SELECT count(*) FROM shipments WHERE carrier_company_id = ? AND id::text NOT LIKE 'e6%')""",
                Integer.class, PARTNER, PARTNER, PARTNER, PARTNER)).isZero();
        assertThat(jdbc.queryForList("SELECT seq_key FROM number_sequences WHERE seq_key LIKE '%:%' ORDER BY seq_key",
                String.class)).containsExactly(PARTNER + ":DW/2026/12", PARTNER + ":TW");

        Map<String, Object> shipment = jdbc.queryForMap("""
                SELECT kind, sales_order_id, sales_order_number, seller_company_id, carrier_company_id, buyer_company_id,
                       status, number FROM shipments WHERE id::text LIKE 'e6%'""");
        assertThat(shipment).containsEntry("kind", "DIRECT").containsEntry("status", "DELIVERED")
                .containsEntry("number", "DW/2026/12/0001").containsEntry("sales_order_number", "ZS/2026/12/0001")
                .containsEntry("seller_company_id", PARTNER).containsEntry("carrier_company_id", PARTNER);
        assertThat(shipment.get("buyer_company_id")).isNull();
        assertThat(shipment.get("sales_order_id")).isEqualTo(UUID.fromString("91800000-0000-0000-0000-000000000030"));

        assertThat(jdbc.queryForList("SELECT plate FROM vehicles WHERE carrier_company_id = ? ORDER BY plate", String.class,
                PARTNER)).containsExactly("KR 5T118", "KR 7M201");
        assertThat(jdbc.queryForList("""
                SELECT user_id::text || ' ' || source || ' ' || status FROM drivers WHERE carrier_company_id = ? ORDER BY slug""",
                String.class, PARTNER)).containsExactly("10000000-0000-0000-0000-000000000036 ACCOUNT ACTIVE",
                "10000000-0000-0000-0000-000000000037 ACCOUNT ACTIVE");
        Map<String, Object> self = jdbc.queryForMap("SELECT * FROM self_delivery_settings WHERE carrier_company_id = ?", PARTNER);
        assertThat(self).containsEntry("enabled", true).containsEntry("depot_code", "KRK").containsEntry("radius_km", 50);
        assertThat(self.get("base_price_net").toString()).isEqualTo("60.00");
        assertThat(self.get("price_per_km_net").toString()).isEqualTo("2.20");
        assertThat(jdbc.queryForObject("SELECT modules FROM company_entitlements WHERE company_id = ? AND version = 0",
                String.class, PARTNER)).isEqualTo("MARKET,TRANSPORT,COURIERS");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fleet_audit WHERE carrier_company_id = ?", Integer.class, PARTNER))
                .isEqualTo(6);
    }

    /**
     * The platform's demo fleet as it was at baseline 043ba623, measured on a stand seeded from that commit: counts
     * and a checksum of the stable identity columns of the seeded vehicles, drivers and trips (state columns such as
     * status or odometer and date-relative columns are left out).
     */
    @Test
    @DisplayName("platformSeedRowsUnchanged")
    void platformSeedRowsUnchanged() {
        JdbcTemplate jdbc = jdbc(V9Db.seeded());
        assertThat(jdbc.queryForMap("""
                SELECT count(*) AS n, md5(string_agg(concat_ws('|', id, slug, plate, type_code, depot_code), ';' ORDER BY id)) AS h
                FROM vehicles WHERE carrier_company_id = ? AND id::text LIKE '52000000-%'""", PLATFORM))
                .containsEntry("n", 11L).containsEntry("h", "855b5bb5b976bc89fa8f2c2e6fce8d82");
        assertThat(jdbc.queryForMap("""
                SELECT count(*) AS n, md5(string_agg(concat_ws('|', id, slug, name, email, user_id, depot_code), ';' ORDER BY id)) AS h
                FROM drivers WHERE carrier_company_id = ? AND id::text LIKE '53000000-%'""", PLATFORM))
                .containsEntry("n", 6L).containsEntry("h", "d6141337ea78f70518b6db99a91c6ad7");
        assertThat(jdbc.queryForMap("""
                SELECT count(*) AS n, md5(string_agg(concat_ws('|', id, number, vehicle_id, driver_id, depot_code), ';' ORDER BY id)) AS h
                FROM trips WHERE carrier_company_id = ? AND id::text LIKE '56000000-%'""", PLATFORM))
                .containsEntry("n", 2L).containsEntry("h", "0a154d9b085215dec4969522ffb886bf");
        // the partner block adds nothing to the platform carrier
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vehicles WHERE carrier_company_id = ?", Integer.class, PLATFORM)).isEqualTo(11);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM drivers WHERE carrier_company_id = ?", Integer.class, PLATFORM)).isEqualTo(6);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM trips WHERE carrier_company_id = ?", Integer.class, PLATFORM)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM depots WHERE carrier_company_id = ?", Integer.class, PLATFORM)).isEqualTo(4);
        assertThat(jdbc.queryForList("SELECT seq_key FROM number_sequences WHERE seq_key NOT LIKE '%:%' ORDER BY seq_key",
                String.class)).doesNotContain("TW", "DW/2026/12");
    }

    @Test
    @DisplayName("nextPartnerTripIsTw0002")
    void nextPartnerTripIsTw0002() {
        JdbcTemplate jdbc = jdbc(V9Db.seeded());
        CarrierNumbers numbers = new CarrierNumbers(new NumberSequences(jdbc));
        CarrierScope scope = new CarrierScope(PARTNER, CarrierKind.PARTNER, null, "system");
        assertThat(numbers.tripNumber(scope)).isEqualTo("TW-0002");
        assertThat(numbers.shipmentNumber(scope, LocalDate.of(2026, 12, 14))).isEqualTo("DW/2026/12/0002");
    }

    private static JdbcTemplate jdbc(Flyway flyway) {
        return new JdbcTemplate(flyway.getConfiguration().getDataSource());
    }

    /** Checksum of every logistic table's rows, except the Flyway history. */
    private static Map<String, String> snapshot(JdbcTemplate jdbc) {
        List<String> tables = jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = 'logistic' AND table_type = 'BASE TABLE' AND table_name <> 'flyway_schema_history'
                ORDER BY table_name""", String.class);
        Map<String, String> out = new TreeMap<>();
        for (String table : tables) {
            out.put(table, jdbc.queryForObject("SELECT coalesce(md5(string_agg(t::text, '|' ORDER BY t::text)), '') || ':' || count(*) FROM logistic."
                    + table + " t", String.class));
        }
        return out;
    }
}
