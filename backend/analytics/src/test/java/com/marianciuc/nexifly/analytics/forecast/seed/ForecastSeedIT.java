package com.marianciuc.nexifly.analytics.forecast.seed;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** The repeatable seed: idempotent, scoped to its own ids, deterministic and anchored on {@code seed_today}. */
class ForecastSeedIT extends SeedItBase {

    static final String TODAY = "2026-12-07";

    @Test
    void appliesTwiceWithoutChange() {
        applySeed(TODAY);
        int sales = count("SELECT count(*) FROM direct_sale_lines");
        int purchases = count("SELECT count(*) FROM direct_purchase_lines");
        int orders = count("SELECT count(*) FROM order_facts");
        int lines = count("SELECT count(*) FROM order_line_facts");
        String first = fingerprint();

        applySeed(TODAY);

        assertThat(count("SELECT count(*) FROM direct_sale_lines")).isEqualTo(sales);
        assertThat(count("SELECT count(*) FROM direct_purchase_lines")).isEqualTo(purchases);
        assertThat(count("SELECT count(*) FROM order_facts")).isEqualTo(orders);
        assertThat(count("SELECT count(*) FROM order_line_facts")).isEqualTo(lines);
        assertThat(fingerprint()).isEqualTo(first);
        assertThat(sales).isGreaterThan(8 * 40);
        assertThat(purchases).isGreaterThan(6 * 10);
        assertThat(orders).isEqualTo(2 * 52);
        assertThat(lines).isEqualTo(orders);
    }

    @Test
    void shapeOfTheHistory() {
        applySeed(TODAY);

        assertThat(count("""
                SELECT count(DISTINCT date_trunc('week', posted_at AT TIME ZONE 'Europe/Warsaw'))
                FROM direct_sale_lines WHERE product_id = ?""", product(3 + 1))).isEqualTo(104);
        assertThat(count("SELECT count(DISTINCT product_id) FROM direct_sale_lines")).isEqualTo(8);
        assertThat(text("SELECT min(date_trunc('week', posted_at AT TIME ZONE 'Europe/Warsaw'))::date::text "
                + "FROM direct_sale_lines WHERE product_id = ?", product(4))).isEqualTo("2024-12-09");
        assertThat(count("""
                SELECT count(DISTINCT date_trunc('week', posted_at AT TIME ZONE 'Europe/Warsaw'))
                FROM direct_sale_lines WHERE product_id = ?""", product(1))).isEqualTo(130);
        assertThat(text("SELECT max(posted_at AT TIME ZONE 'Europe/Warsaw')::date::text FROM direct_sale_lines"))
                .isLessThan("2026-12-07");
        assertThat(count("SELECT count(DISTINCT counterparty_id) FROM direct_sale_lines")).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM direct_sale_lines WHERE document_number !~ '^WZ/[0-9]{4}/[0-9]{2}/9[0-9]{3}$'"))
                .isZero();
        assertThat(count("SELECT count(DISTINCT supplier_id) FROM direct_purchase_lines")).isEqualTo(2);
        assertThat(count("""
                SELECT count(*) FROM direct_purchase_lines
                WHERE sent_at IS NULL OR order_date IS NULL OR posted_at::date - order_date NOT BETWEEN 5 AND 16""")).isZero();
        assertThat(count("SELECT count(DISTINCT buyer_company_id) FROM order_facts")).isEqualTo(2);
    }

    @Test
    void deletesOnlyItsOwnRows() {
        UUID foreignDoc = UUID.fromString("96000000-0000-0000-0000-000000000001");
        UUID agroDoc = UUID.fromString("0c000000-0000-0000-0000-000000000002");
        for (UUID[] d : new UUID[][] {{foreignDoc, B}, {agroDoc, AGRO}}) {
            jdbc.update("""
                    INSERT INTO direct_sale_lines (document_id, product_id, company_id, posted_at, quantity)
                    VALUES (?, ?, ?, ?, 7)""", d[0], product(1), d[1], Timestamp.from(Instant.parse("2026-11-04T10:00:00Z")));
        }
        UUID demoOrder = UUID.fromString("a0000000-0000-0000-0000-000000000001");
        jdbc.update("""
                INSERT INTO order_facts (order_id, seller_company_id, buyer_company_id, status, submitted_at)
                VALUES (?, ?, ?, 'COMPLETED', now())""", demoOrder, AGRO, BALTYK);
        jdbc.update("INSERT INTO order_line_facts (order_id, line_key, offer_id, quantity, line_net) "
                + "VALUES (?, 'L1', ?, 3, 0)", demoOrder, product(1).toString());
        jdbc.update("""
                INSERT INTO company_entitlements (company_id, plan, modules, features, version, updated_at)
                VALUES (?, 'START', '', '', 4, now())""", B);
        jdbc.update("INSERT INTO forecast_settings (company_id, updated_at) VALUES (?, now())", B);

        applySeed(TODAY);
        applySeed(TODAY);

        assertThat(count("SELECT count(*) FROM direct_sale_lines WHERE document_id IN (?, ?)", foreignDoc, agroDoc))
                .isEqualTo(2);
        assertThat(count("SELECT count(*) FROM order_facts WHERE order_id = ?", demoOrder)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM order_line_facts WHERE order_id = ?", demoOrder)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM company_entitlements WHERE company_id = ? AND version = 4", B))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM forecast_settings WHERE company_id = ?", B)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM direct_sale_lines WHERE company_id <> ?", AGRO)).isEqualTo(1);
    }

    @Test
    void entitlementsOfDemoCompanies() {
        applySeed(TODAY);

        assertThat(text("SELECT plan || '/' || features || '/' || version FROM company_entitlements WHERE company_id = ?",
                AGRO)).isEqualTo("MAGAZYN_PRO/API,BIN_LOCATIONS,FORECAST/0");
        assertThat(count("SELECT count(*) FROM company_entitlements")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM forecast_settings WHERE company_id = ? AND service_level = 0.950 "
                + "AND review_weeks = 2 AND overstock_weeks = 12 AND dead_stock_days = 90 "
                + "AND default_lead_time_days = 14 AND version = 0", AGRO)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM forecast_settings")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM forecast_runs")).isZero();
    }

    @Test
    void staleMagazynRowsOfAnOlderSeedAreRepairedAndRealEventsWin() {
        for (UUID c : new UUID[] {MEGA, BALTYK}) {
            jdbc.update("""
                    INSERT INTO company_entitlements (company_id, plan, modules, features, version, updated_at)
                    VALUES (?, 'MAGAZYN', 'MARKET', '', 0, now())""", c);
        }
        jdbc.update("""
                INSERT INTO company_entitlements (company_id, plan, modules, features, version, updated_at)
                VALUES (?, 'START', '', '', 3, now())""", B);

        applySeed(TODAY);

        for (UUID c : new UUID[] {MEGA, BALTYK}) {
            assertThat(text("SELECT plan || '/' || features || '/' || version FROM company_entitlements "
                    + "WHERE company_id = ?", c)).isEqualTo("MAGAZYN_PRO/API,BIN_LOCATIONS,FORECAST/0");
        }
        assertThat(text("SELECT plan || '/' || version FROM company_entitlements WHERE company_id = ?", B))
                .isEqualTo("START/3");
    }

    @Test
    void realEntitlementEventAndEditedSettingsSurviveARestart() {
        applySeed(TODAY);
        jdbc.update("UPDATE company_entitlements SET plan = 'START', features = '', version = 3 WHERE company_id = ?",
                AGRO);
        jdbc.update("UPDATE forecast_settings SET review_weeks = 4, version = 2 WHERE company_id = ?", AGRO);

        applySeed(TODAY);

        assertThat(text("SELECT plan || '/' || version FROM company_entitlements WHERE company_id = ?", AGRO))
                .isEqualTo("START/3");
        assertThat(text("SELECT review_weeks || '/' || version FROM forecast_settings WHERE company_id = ?", AGRO))
                .isEqualTo("4/2");
    }

    @Test
    void noRandomAndAnchorRespected() {
        applySeed(TODAY);
        String first = fingerprint();
        jdbc.execute("TRUNCATE direct_sale_lines, direct_purchase_lines, order_facts, order_line_facts, "
                + "company_entitlements, forecast_settings");
        applySeed(TODAY);
        assertThat(fingerprint()).isEqualTo(first);

        String lastWeek = text("SELECT max(posted_at AT TIME ZONE 'Europe/Warsaw')::date::text FROM direct_sale_lines");
        jdbc.execute("TRUNCATE direct_sale_lines, direct_purchase_lines, order_facts, order_line_facts, "
                + "company_entitlements, forecast_settings");
        applySeed("2026-12-14");
        String shifted = text("SELECT max(posted_at AT TIME ZONE 'Europe/Warsaw')::date::text FROM direct_sale_lines");
        assertThat(java.time.LocalDate.parse(shifted)).isEqualTo(java.time.LocalDate.parse(lastWeek).plusDays(7));
        assertThat(fingerprint()).isNotEqualTo(first);
    }
}
