package com.marianciuc.nexifly.inventory.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.plan.Entitlements;
import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.commons.plan.Plan;
import com.marianciuc.nexifly.commons.plan.PlanFeature;
import com.marianciuc.nexifly.commons.plan.PlanModule;
import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class EntitlementsProjectionIT extends IntegrationTestBase {

    @Autowired
    EntitlementsProjection projection;
    @Autowired
    EntitlementsListener listener;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void unknownCompany_getsStartDefaults() {
        assertThat(projection.forCompany(UUID.randomUUID())).isEqualTo(Entitlements.startDefaults());
    }

    @Test
    void event_isAppliedOnce() {
        UUID company = UUID.randomUUID();
        String event = PlanEvents.event(UUID.randomUUID(),
                new EntitlementsPayload(company, 1, "MAGAZYN", List.of("MARKET"), List.of(), 3, 3, null));
        listener.onMessage(event);
        assertThat(projection.forCompany(company).plan()).isEqualTo(Plan.MAGAZYN);

        // a redelivery of the same eventId is a no-op even when the version check alone would let it through
        jdbc.update("UPDATE company_entitlements SET plan = 'START', version = 0 WHERE company_id = ?", company);
        listener.onMessage(event);
        assertThat(projection.forCompany(company).plan()).isEqualTo(Plan.START);
    }

    @Test
    void olderVersion_doesNotOverwriteNewer() {
        UUID company = UUID.randomUUID();
        listener.onMessage(PlanEvents.magazyn(company, 5, List.of("MARKET")));
        listener.onMessage(PlanEvents.start(company, 3));

        Entitlements e = projection.forCompany(company);
        assertThat(e.plan()).isEqualTo(Plan.MAGAZYN);
        assertThat(e.maxWarehouses()).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT version FROM company_entitlements WHERE company_id = ?", Long.class,
                company)).isEqualTo(5L);
        assertThat(projection.apply(new EntitlementsPayload(company, 4, "START", List.of(), List.of(), 1, 1, 50)))
                .isFalse();
        assertThat(projection.apply(new EntitlementsPayload(company, 5, "MAGAZYN_PRO", List.of("MARKET"),
                List.of("FORECAST"), null, 10, null))).isTrue();
        assertThat(projection.forCompany(company).plan()).isEqualTo(Plan.MAGAZYN_PRO);
    }

    @Test
    void seededCompanies_areMagazynPro() {
        Entitlements agro = projection.forCompany(AGRO);
        assertThat(agro.plan()).isEqualTo(Plan.MAGAZYN_PRO);
        assertThat(agro.modules()).containsExactly(PlanModule.MARKET);
        assertThat(agro.features()).containsExactlyInAnyOrder(PlanFeature.FORECAST, PlanFeature.BIN_LOCATIONS,
                PlanFeature.API);
        assertThat(agro.maxWarehouses()).isNull();
        assertThat(agro.maxUsers()).isEqualTo(10);
        assertThat(agro.maxDocumentsPerMonth()).isNull();
    }

    @Test
    void unknownPlanCode_isSkippedWithoutFailing() {
        UUID company = UUID.randomUUID();
        String event = PlanEvents.event(UUID.randomUUID(),
                new EntitlementsPayload(company, 1, "PLATINUM", List.of(), List.of(), null, null, null));
        assertThatCode(() -> listener.onMessage(event)).doesNotThrowAnyException();
        assertThatCode(() -> listener.onMessage("{not json")).doesNotThrowAnyException();
        assertThat(projection.forCompany(company)).isEqualTo(Entitlements.startDefaults());
    }
}
