package com.marianciuc.nexifly.integration.fx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** V9 on a real PostgreSQL: the table accepts both kinds of rows and refuses a rate that contradicts its flag. */
@Tag("integration")
class FxRatesMigrationIT {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    static JdbcTemplate jdbc;

    @BeforeAll
    static void start() {
        POSTGRES.start();
        String url = POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=integration";
        DriverManagerDataSource ds = new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(ds);
        Flyway.configure().dataSource(ds).schemas("integration").defaultSchema("integration")
                .locations("classpath:db/migration", "classpath:db/commons").load().migrate();
    }

    @Test
    void storesPublishedAndMissingDays() {
        jdbc.update("INSERT INTO fx_rates (source, currency, rate_date, published, mid, table_no) "
                + "VALUES ('LIVE', 'EUR', '2026-12-11', TRUE, 4.4788, '241/A/NBP/2026')");
        jdbc.update("INSERT INTO fx_rates (source, currency, rate_date, published) VALUES ('LIVE', 'EUR', '2026-12-13', FALSE)");

        assertThat(jdbc.queryForObject("SELECT mid FROM fx_rates WHERE rate_date = '2026-12-11'", java.math.BigDecimal.class))
                .isEqualByComparingTo("4.4788");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fx_rates WHERE source = 'LIVE' AND currency = 'EUR'", Integer.class)).isEqualTo(2);
    }

    @Test
    void refusesContradictionsAndDuplicates() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO fx_rates (source, currency, rate_date, published, mid) "
                + "VALUES ('LIVE', 'USD', '2026-12-11', TRUE, NULL)")).isNotNull();
        assertThatThrownBy(() -> jdbc.update("INSERT INTO fx_rates (source, currency, rate_date, published) "
                + "VALUES ('FOO', 'USD', '2026-12-11', FALSE)")).isNotNull();
        jdbc.update("INSERT INTO fx_rates (source, currency, rate_date, published) VALUES ('MOCK', 'USD', '2026-12-13', FALSE)");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO fx_rates (source, currency, rate_date, published) "
                + "VALUES ('MOCK', 'USD', '2026-12-13', FALSE)")).isNotNull();
    }
}
