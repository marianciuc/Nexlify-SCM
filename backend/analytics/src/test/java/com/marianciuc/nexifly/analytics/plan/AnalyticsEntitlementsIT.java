package com.marianciuc.nexifly.analytics.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.marianciuc.nexifly.analytics.forecast.ForecastItBase;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.plan.Entitlements;
import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.commons.plan.Plan;
import com.marianciuc.nexifly.commons.plan.PlanFeature;

class AnalyticsEntitlementsIT extends ForecastItBase {

    @Autowired
    AnalyticsEntitlements entitlements;

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE company_entitlements");
    }

    static EntitlementsPayload payload(UUID company, long version, String plan, List<String> features) {
        return new EntitlementsPayload(company, version, plan, List.of("MARKET"), features, null, null, null);
    }

    @Test
    void noRowIsStartAndForecastIs402() {
        UUID company = UUID.randomUUID();
        assertThat(entitlements.forCompany(company).plan()).isEqualTo(Plan.START);
        assertThatThrownBy(() -> entitlements.requireForecast(company))
                .isInstanceOfSatisfying(DomainException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("FEATURE_NOT_IN_PLAN");
                    assertThat(e.getHttpStatus().value()).isEqualTo(402);
                    assertThat(e.getProperties()).containsEntry("feature", "FORECAST");
                });
    }

    @Test
    void newerVersionApplies() {
        UUID company = UUID.randomUUID();
        assertThat(entitlements.apply(payload(company, 1, "MAGAZYN", List.of()))).isTrue();
        assertThat(entitlements.apply(payload(company, 2, "MAGAZYN_PRO", List.of("FORECAST")))).isTrue();
        Entitlements e = entitlements.forCompany(company);
        assertThat(e.plan()).isEqualTo(Plan.MAGAZYN_PRO);
        assertThat(e.has(PlanFeature.FORECAST)).isTrue();
        entitlements.requireForecast(company);
    }

    @Test
    void olderVersionIgnored() {
        UUID company = UUID.randomUUID();
        assertThat(entitlements.apply(payload(company, 3, "MAGAZYN_PRO", List.of("FORECAST")))).isTrue();
        assertThat(entitlements.apply(payload(company, 2, "MAGAZYN", List.of()))).isFalse();
        assertThat(entitlements.forCompany(company).plan()).isEqualTo(Plan.MAGAZYN_PRO);
    }

    @Test
    void companiesWithForecastListsOnlyThem() {
        UUID pro = UUID.randomUUID();
        UUID basic = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        entitlements.apply(payload(pro, 1, "MAGAZYN_PRO", List.of("API", "FORECAST")));
        entitlements.apply(payload(basic, 1, "MAGAZYN", List.of("API")));
        entitlements.apply(payload(other, 1, "START", List.of()));
        assertThat(entitlements.companiesWithForecast()).containsExactly(pro);
    }

    @Test
    void v5BackfillsSellersAsProVersion0() {
        try (PostgreSQLContainer pg = new PostgreSQLContainer("postgres:16-alpine")) {
            pg.start();
            DriverManagerDataSource ds = new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
            var base = Flyway.configure().dataSource(ds).schemas("analytics").defaultSchema("analytics")
                    .createSchemas(true).locations("classpath:db/migration", "classpath:db/commons");
            base.target("4").load().migrate();
            JdbcTemplate j = new JdbcTemplate(ds);
            UUID seller = UUID.randomUUID();
            UUID buyer = UUID.randomUUID();
            j.update("INSERT INTO analytics.company_dim (company_id, name, capabilities) VALUES (?, 'S', 'BUY,SELL')", seller);
            j.update("INSERT INTO analytics.company_dim (company_id, name, capabilities) VALUES (?, 'B', 'BUY')", buyer);
            base.target("latest").load().migrate();

            var row = j.queryForMap("SELECT plan, features, version FROM analytics.company_entitlements WHERE company_id = ?", seller);
            assertThat(row.get("plan")).isEqualTo("MAGAZYN_PRO");
            assertThat((String) row.get("features")).contains("FORECAST");
            assertThat(((Number) row.get("version")).longValue()).isZero();
            assertThat(j.queryForObject("SELECT count(*) FROM analytics.company_entitlements WHERE company_id = ?",
                    Integer.class, buyer)).isZero();
        }
    }
}
