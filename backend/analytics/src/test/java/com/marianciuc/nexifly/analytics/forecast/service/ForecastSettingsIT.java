package com.marianciuc.nexifly.analytics.forecast.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;

import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSettingsInput;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSettingsSaved;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSettingsView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SettingsInput;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SettingsSaved;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SettingsView;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.FieldViolation;

/** Spec 5.12: company and product settings, their ranges, versions and audit. */
class ForecastSettingsIT extends ForecastServiceItBase {

    static final SettingsInput VALID = new SettingsInput("0.950", 2, 12, 90, 14, 0L);

    @Autowired
    ForecastSettingsService settings;
    @Autowired
    ForecastRunService runs;

    static SettingsInput with(UnaryOperator<SettingsInput> f) {
        return f.apply(VALID);
    }

    @Test
    void defaultsWithoutRow() {
        SettingsView v = settings.get(A);
        assertThat(v).isEqualTo(new SettingsView("0.950", 2, 12, 90, 14, 0L, null, null));
        assertThat(SettingsSnapshot.of(v).level().z()).isEqualTo(1.6449);
        productDim(A, P1);
        assertThat(settings.getProduct(A, P1))
                .isEqualTo(new ProductSettingsView(P1.toString(), null, false, null, 0L, null, null));
        assertThat(settings.productSettings(A)).isEmpty();
    }

    @Test
    void eachBoundIs422WithField() {
        record Case(SettingsInput in, String field) {
        }
        List<Case> cases = List.of(
                new Case(new SettingsInput("0.96", 2, 12, 90, 14, 0L), "serviceLevel"),
                new Case(new SettingsInput("abc", 2, 12, 90, 14, 0L), "serviceLevel"),
                new Case(new SettingsInput(null, 2, 12, 90, 14, 0L), "serviceLevel"),
                new Case(new SettingsInput("0.950", 0, 12, 90, 14, 0L), "reviewWeeks"),
                new Case(new SettingsInput("0.950", 9, 12, 90, 14, 0L), "reviewWeeks"),
                new Case(new SettingsInput("0.950", 2, 3, 90, 14, 0L), "overstockWeeks"),
                new Case(new SettingsInput("0.950", 2, 53, 90, 14, 0L), "overstockWeeks"),
                new Case(new SettingsInput("0.950", 2, 12, 29, 14, 0L), "deadStockDays"),
                new Case(new SettingsInput("0.950", 2, 12, 366, 14, 0L), "deadStockDays"),
                new Case(new SettingsInput("0.950", 2, 12, 90, 0, 0L), "defaultLeadTimeDays"),
                new Case(new SettingsInput("0.950", 2, 12, 90, 181, 0L), "defaultLeadTimeDays"),
                new Case(new SettingsInput("0.950", 2, 12, 90, null, 0L), "defaultLeadTimeDays"),
                new Case(new SettingsInput("0.950", 2, 12, 90, 14, null), "version"));
        for (Case c : cases) {
            assertThatThrownBy(() -> settings.update(A, c.in(), ANNA)).as(c.field()).isInstanceOf(DomainException.class)
                    .satisfies(e -> {
                        DomainException d = (DomainException) e;
                        assertThat(d.getCode()).isEqualTo("FORECAST_SETTINGS_INVALID");
                        assertThat(d.getHttpStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                        assertThat(d.getErrors()).extracting(FieldViolation::field).containsExactly(c.field());
                    });
        }
        productDim(A, P1);
        for (Integer lead : new Integer[] {0, 181}) {
            assertThatThrownBy(() -> settings.updateProduct(A, P1, new ProductSettingsInput(lead, false, null, 0L),
                    ANNA)).isInstanceOf(DomainException.class)
                    .satisfies(e -> assertThat(((DomainException) e).getErrors()).extracting(FieldViolation::field)
                            .containsExactly("leadTimeDays"));
        }
        assertThatThrownBy(() -> settings.updateProduct(A, P1,
                new ProductSettingsInput(null, false, "x".repeat(501), null), ANNA))
                .isInstanceOf(DomainException.class)
                .satisfies(e -> assertThat(((DomainException) e).getErrors()).extracting(FieldViolation::field)
                        .containsExactly("note", "version"));
        assertThat(count("SELECT count(*) FROM forecast_settings")).isZero();

        SettingsView edge = settings.update(A, new SettingsInput("0.99", 8, 52, 365, 180, 0L), ANNA);
        assertThat(edge.serviceLevel()).isEqualTo("0.990");
        assertThat(settings.update(A, new SettingsInput("0.900", 1, 4, 30, 1, 1L), ANNA).version()).isEqualTo(2);
    }

    @Test
    void staleVersionIs409() {
        SettingsView v1 = settings.update(A, with(s -> s), ANNA);
        assertThat(v1.version()).isEqualTo(1);
        assertThat(v1.updatedByEmail()).isEqualTo("anna@firma.pl");
        assertThat(v1.updatedAt()).isEqualTo("2026-12-08T10:00:00Z");

        assertThatThrownBy(() -> settings.update(A, VALID, ANNA)).isInstanceOf(OptimisticLockingFailureException.class);
        assertThatThrownBy(() -> settings.update(B, new SettingsInput("0.950", 2, 12, 90, 14, 3L), ANNA))
                .isInstanceOf(OptimisticLockingFailureException.class);

        productDim(A, P1);
        settings.updateProduct(A, P1, new ProductSettingsInput(5, false, null, 0L), ANNA);
        assertThatThrownBy(() -> settings.updateProduct(A, P1, new ProductSettingsInput(6, false, null, 0L), ANNA))
                .isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(settings.getProduct(A, P1).leadTimeDays()).isEqualTo(5);
    }

    @Test
    void auditHasBeforeAndAfterAndEmail() {
        settings.update(A, new SettingsInput("0.975", 4, 12, 90, 14, 0L), ANNA);

        assertThat(text("SELECT action FROM forecast_audit WHERE company_id = ?", A)).isEqualTo("SETTINGS_UPDATED");
        assertThat(text("SELECT actor_email FROM forecast_audit WHERE company_id = ?", A)).isEqualTo("anna@firma.pl");
        assertThat(text("SELECT details->'before'->>'reviewWeeks' FROM forecast_audit")).isEqualTo("2");
        assertThat(text("SELECT details->'after'->>'reviewWeeks' FROM forecast_audit")).isEqualTo("4");
        assertThat(text("SELECT details->'after'->>'serviceLevel' FROM forecast_audit")).isEqualTo("0.975");
        assertThat(text("SELECT actor_id::text FROM forecast_audit")).isEqualTo(ANNA.id().toString());
    }

    @Test
    void settingsSaveDefersRunWhenTooSoon() {
        when(snapshots.snapshot(any())).thenReturn(snap(stock(P1, "P-1", 3)));
        runs.runManual(A, ANNA);

        CLOCK.set(NOW.plusSeconds(60));
        SettingsSaved deferred = runs.saveSettingsAndRun(A, new SettingsInput("0.990", 2, 12, 90, 14, 0L), ANNA);
        assertThat(deferred.runDeferred()).isTrue();
        assertThat(deferred.run()).isNull();
        assertThat(deferred.nextAllowedAt()).isEqualTo("2026-12-08T10:10:00Z");
        assertThat(deferred.settings().serviceLevel()).isEqualTo("0.990");
        assertThat(settings.get(A).version()).isEqualTo(1);

        CLOCK.set(NOW.plusSeconds(11 * 60));
        SettingsSaved ran = runs.saveSettingsAndRun(A, new SettingsInput("0.900", 2, 12, 90, 14, 1L), ANNA);
        assertThat(ran.runDeferred()).isFalse();
        assertThat(ran.nextAllowedAt()).isNull();
        assertThat(ran.run().trigger()).isEqualTo("SETTINGS");
        assertThat(ran.run().status()).isEqualTo("OK");
        assertThat(text("SELECT settings->>'serviceLevel' FROM forecast_runs WHERE trigger = 'SETTINGS'"))
                .isEqualTo("0.900");

        CLOCK.set(NOW.plusSeconds(12 * 60));
        assertThatThrownBy(() -> runs.runManual(A, ANNA)).isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).getCode()).isEqualTo("FORECAST_RUN_TOO_SOON");
    }

    @Test
    void productOverrideNullClears() {
        when(snapshots.snapshot(any())).thenReturn(snap(stock(P1, "P-1", 3), stock(P2, "P-2", 3)));
        productDim(A, P1);

        ProductSettingsSaved set = runs.saveProductSettingsAndRun(A, P1,
                new ProductSettingsInput(21, true, "  sezon  ", 0L), ANNA);
        assertThat(set.settings()).isEqualTo(new ProductSettingsView(P1.toString(), 21, true, "sezon", 1L,
                "2026-12-08T10:00:00Z", "anna@firma.pl"));
        assertThat(text("SELECT trigger FROM forecast_runs")).isEqualTo("PRODUCT");
        assertThat(count("SELECT products FROM forecast_runs")).isEqualTo(1);
        assertThat(set.item().productId()).isEqualTo(P1.toString());
        assertThat(set.item().status()).isEqualTo("EXCLUDED");
        assertThat(set.item().leadTimeSource()).isEqualTo("OVERRIDE");
        assertThat(text("SELECT status FROM forecast_results")).isEqualTo("EXCLUDED");
        assertThat(text("SELECT lead_time_source FROM forecast_results")).isEqualTo("OVERRIDE");

        ProductSettingsView cleared = settings.updateProduct(A, P1, new ProductSettingsInput(null, null, " ", 1L), ANNA);
        assertThat(cleared.leadTimeDays()).isNull();
        assertThat(cleared.excluded()).isFalse();
        assertThat(cleared.note()).isNull();
        assertThat(cleared.version()).isEqualTo(2);

        List<String> before = jdbc.queryForList("""
                SELECT coalesce(details->'before'->>'leadTimeDays', '—') FROM forecast_audit
                WHERE action = 'PRODUCT_SETTINGS_UPDATED' AND product_id = ? ORDER BY id""", String.class, P1);
        List<String> after = jdbc.queryForList("""
                SELECT coalesce(details->'after'->>'leadTimeDays', '—') FROM forecast_audit
                WHERE action = 'PRODUCT_SETTINGS_UPDATED' AND product_id = ? ORDER BY id""", String.class, P1);
        assertThat(before).containsExactly("—", "21");
        assertThat(after).containsExactly("21", "—");
    }

    @Test
    void foreignProductIs404() {
        productDim(B, P1);

        assertThatThrownBy(() -> settings.updateProduct(A, P1, new ProductSettingsInput(7, false, null, 0L), ANNA))
                .isInstanceOf(DomainException.class).satisfies(e -> {
                    assertThat(((DomainException) e).getCode()).isEqualTo("NOT_FOUND");
                    assertThat(((DomainException) e).getHttpStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                });
        assertThatThrownBy(() -> settings.getProduct(A, P2)).isInstanceOf(DomainException.class);
        assertThat(count("SELECT count(*) FROM forecast_product_settings")).isZero();
    }
}
