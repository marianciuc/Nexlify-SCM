package com.marianciuc.nexifly.commons.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class EntitlementsTest {

    @Test
    void startDefaults_areOneWarehouseOneUserFiftyDocuments() {
        Entitlements e = Entitlements.startDefaults();

        assertThat(e.plan()).isEqualTo(Plan.START);
        assertThat(e.maxWarehouses()).isEqualTo(1);
        assertThat(e.maxUsers()).isEqualTo(1);
        assertThat(e.maxDocumentsPerMonth()).isEqualTo(50);
        assertThat(e.modules()).isEmpty();
        assertThat(e.features()).isEmpty();
    }

    @Test
    void requireRoom_passesBelowMax_throwsAtMax() {
        Entitlements e = Entitlements.startDefaults();

        assertThatCode(() -> e.requireRoom(PlanLimit.WAREHOUSES, 0)).doesNotThrowAnyException();
        assertThatThrownBy(() -> e.requireRoom(PlanLimit.WAREHOUSES, 1))
                .isInstanceOfSatisfying(DomainException.class, ex -> {
                    assertThat(ex.getCode()).isEqualTo("PLAN_LIMIT_EXCEEDED");
                    assertThat(ex.getHttpStatus()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
                    assertThat(ex.getProperties()).containsEntry("limit", "WAREHOUSES")
                            .containsEntry("max", 1).containsEntry("current", 1L);
                });
    }

    @Test
    void requireRoom_nullMaxNeverThrows() {
        Entitlements e = new Entitlements(Plan.MAGAZYN_PRO, Set.of(), Set.of(), null, null, null);

        assertThat(e.max(PlanLimit.WAREHOUSES)).isNull();
        assertThatCode(() -> e.requireRoom(PlanLimit.WAREHOUSES, 1_000_000)).doesNotThrowAnyException();
    }

    @Test
    void requireFeature_and_requireModule_throw402() {
        Entitlements e = Entitlements.startDefaults();

        assertThatThrownBy(() -> e.requireFeature(PlanFeature.FORECAST))
                .isInstanceOfSatisfying(DomainException.class, ex -> {
                    assertThat(ex.getCode()).isEqualTo("FEATURE_NOT_IN_PLAN");
                    assertThat(ex.getHttpStatus()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
                    assertThat(ex.getProperties()).containsEntry("feature", "FORECAST");
                });
        assertThatThrownBy(() -> e.requireModule(PlanModule.MARKET))
                .isInstanceOfSatisfying(DomainException.class, ex -> {
                    assertThat(ex.getCode()).isEqualTo("MODULE_NOT_ENABLED");
                    assertThat(ex.getHttpStatus()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
                    assertThat(ex.getProperties()).containsEntry("module", "MARKET");
                });
    }

    @Test
    void requireFeature_and_requireModule_passWhenGranted() {
        Entitlements e = new Entitlements(Plan.MAGAZYN, Set.of(PlanModule.MARKET), Set.of(PlanFeature.API), 3, 5, null);

        assertThat(e.has(PlanModule.MARKET)).isTrue();
        assertThat(e.has(PlanFeature.API)).isTrue();
        assertThat(e.max(PlanLimit.USERS)).isEqualTo(5);
        assertThatCode(() -> e.requireModule(PlanModule.MARKET)).doesNotThrowAnyException();
        assertThatCode(() -> e.requireFeature(PlanFeature.API)).doesNotThrowAnyException();
    }

    @Test
    void payload_roundTrip_ignoresUnknownCodes() {
        EntitlementsPayload p = new EntitlementsPayload(UUID.randomUUID(), 3, "MAGAZYN",
                List.of("MARKET", "FUTURE_X"), List.of("API", "FUTURE_F"), 2, 4, null);

        Entitlements e = p.toEntitlements();

        assertThat(e.modules()).containsExactly(PlanModule.MARKET);
        assertThat(e.features()).containsExactly(PlanFeature.API);
        assertThat(e.plan()).isEqualTo(Plan.MAGAZYN);
        assertThat(e.maxDocumentsPerMonth()).isNull();
    }

    @Test
    void payload_of_copiesEntitlements() {
        UUID id = UUID.randomUUID();
        Entitlements e = new Entitlements(Plan.MAGAZYN_PRO, Set.of(PlanModule.TRANSPORT), Set.of(PlanFeature.FORECAST),
                null, 10, null);

        EntitlementsPayload p = EntitlementsPayload.of(id, 7, e);

        assertThat(p.companyId()).isEqualTo(id);
        assertThat(p.version()).isEqualTo(7);
        assertThat(p.plan()).isEqualTo("MAGAZYN_PRO");
        assertThat(p.modules()).containsExactly("TRANSPORT");
        assertThat(p.features()).containsExactly("FORECAST");
        assertThat(p.toEntitlements()).isEqualTo(e);
    }
}
