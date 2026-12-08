package com.marianciuc.nexifly.analytics.forecast.seed;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.util.UUID;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Autowired;

import com.marianciuc.nexifly.analytics.forecast.service.ForecastServiceItBase;

/**
 * Applies the repeatable demo seed {@code db/seed/R__analytics_forecast_seed.sql} the way Flyway does: one connection,
 * one transaction, with the date anchor pinned by {@code SET nexlify.seed_today} on that connection.
 */
abstract class SeedItBase extends ForecastServiceItBase {

    static final UUID AGRO = UUID.fromString("00000000-0000-0000-0000-000000000020");
    static final UUID MEGA = UUID.fromString("00000000-0000-0000-0000-000000000030");
    static final UUID BALTYK = UUID.fromString("00000000-0000-0000-0000-000000000010");

    @Autowired
    DataSource dataSource;

    /** Product id {@code 30000000-0000-0000-0000-0000000000NN} of the Agro-Pol demo products. */
    static UUID product(int n) {
        return UUID.fromString("30000000-0000-0000-0000-0000000000%02d".formatted(n));
    }

    void applySeed(String today) {
        try (InputStream in = getClass().getResourceAsStream("/db/seed/R__analytics_forecast_seed.sql")) {
            if (in == null) {
                throw new IllegalStateException("db/seed/R__analytics_forecast_seed.sql is not on the classpath");
            }
            String sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            try (Connection c = dataSource.getConnection()) {
                c.setAutoCommit(false);
                try (Statement st = c.createStatement()) {
                    if (today != null) {
                        st.execute("SET nexlify.seed_today = '" + today + "'");
                    }
                    st.execute(sql);
                    c.commit();
                } catch (Exception e) {
                    c.rollback();
                    throw e;
                } finally {
                    try (Statement st = c.createStatement()) {
                        st.execute("RESET nexlify.seed_today");
                    }
                }
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Order-independent fingerprint of every row the seed writes. */
    String fingerprint() {
        return text("""
                SELECT md5(concat_ws('|',
                  (SELECT coalesce(string_agg(t::text, ',' ORDER BY t::text), '') FROM direct_sale_lines t),
                  (SELECT coalesce(string_agg(t::text, ',' ORDER BY t::text), '') FROM direct_purchase_lines t),
                  (SELECT coalesce(string_agg(t::text, ',' ORDER BY t::text), '') FROM order_facts t),
                  (SELECT coalesce(string_agg(t::text, ',' ORDER BY t::text), '') FROM order_line_facts t),
                  (SELECT coalesce(string_agg(t::text, ',' ORDER BY t::text), '')
                     FROM (SELECT company_id, plan, modules, features, version FROM company_entitlements) t),
                  (SELECT coalesce(string_agg(t::text, ',' ORDER BY t::text), '')
                     FROM (SELECT company_id, service_level, review_weeks, overstock_weeks, dead_stock_days,
                                  default_lead_time_days, version FROM forecast_settings) t)))""");
    }
}
