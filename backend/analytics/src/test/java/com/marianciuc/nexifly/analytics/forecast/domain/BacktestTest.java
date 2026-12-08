package com.marianciuc.nexifly.analytics.forecast.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Spec §5.7, §14.1, review focus 1 (no future in the backtest) and 5 (undefined metrics). */
class BacktestTest {

    private static final LocalDate W = LocalDate.of(2026, 1, 5);

    @Test
    void example14_1FixedAlpha() {
        List<BacktestPoint> points = List.of(
                new BacktestPoint(W.plusWeeks(2), 8, 10.4),
                new BacktestPoint(W.plusWeeks(3), 11, 9.92),
                new BacktestPoint(W.plusWeeks(4), 9, 10.136),
                new BacktestPoint(W.plusWeeks(5), 14, 9.9088));

        BacktestResult r = Backtest.evaluate(ForecastMethod.SES, 0.2, points, new double[] {10, 12});

        // ΣA = 42, Σ|e| = 8.7072, Σ(F − A) = −1.6352, Σe² = 24.95481344
        assertThat(r.wape() * 42).isCloseTo(8.7072, within(1e-9));
        assertThat(r.bias() * 42).isCloseTo(-1.6352, within(1e-9));
        assertThat(r.sigmaE() * r.sigmaE() * 4).isCloseTo(24.95481344, within(1e-9));
        assertThat(Round.r4(r.wape())).isEqualTo(0.2073);
        assertThat(Round.r4(r.bias())).isEqualTo(-0.0389);
        assertThat(Round.r4(r.sigmaE())).isEqualTo(2.4977);
        assertThat(Round.r4(r.mase())).isEqualTo(1.0884);
        assertThat(r.reason()).isNull();
        assertThat(r.maseReason()).isNull();
        assertThat(r.method()).isEqualTo(ForecastMethod.SES);
        assertThat(r.alpha()).isEqualTo(0.2);
        assertThat(r.points()).isEqualTo(points);
    }

    @Test
    void windowIsMin13AndNMinus8() {
        assertThat(Backtest.window(30)).isEqualTo(13);
        assertThat(Backtest.window(15)).isEqualTo(7);
        assertThat(Backtest.window(11)).isEqualTo(3);

        BacktestResult longer = Backtest.run(ForecastMethod.MA4, TestSeries.constant(30, 4));
        assertThat(longer.points()).hasSize(13);
        assertThat(longer.points().getFirst().week()).isEqualTo(TestSeries.MON_2024_01_01.plusWeeks(17));
        BacktestResult shorter = Backtest.run(ForecastMethod.MA4, TestSeries.constant(15, 4));
        assertThat(shorter.points()).hasSize(7);

        BacktestResult tooShort = Backtest.run(ForecastMethod.MA4, TestSeries.constant(11, 4));
        assertThat(tooShort.points()).isEmpty();
        assertThat(tooShort.wape()).isNull();
        assertThat(tooShort.bias()).isNull();
        assertThat(tooShort.mase()).isNull();
        assertThat(tooShort.sigmaE()).isNull();
        assertThat(tooShort.reason()).isEqualTo(Backtest.TOO_FEW_WEEKS);
        assertThat(tooShort.maseReason()).isEqualTo(Backtest.TOO_FEW_WEEKS);
    }

    @Test
    void wapeUndefinedWhenNoDemandInWindow() {
        double[] y = new double[20];
        for (int i = 0; i < 8; i++) {
            y[i] = 1 + i % 3;
        }

        BacktestResult r = Backtest.run(ForecastMethod.MA4, new WeeklySeries(W, y));

        assertThat(r.points()).hasSize(12);
        assertThat(r.wape()).isNull();
        assertThat(r.bias()).isNull();
        assertThat(r.reason()).isEqualTo(ForecastMetrics.NO_DEMAND_IN_BACKTEST);
        assertThat(r.sigmaE()).isNotNull().isFinite();
        assertThat(r.mase()).isNotNull().isFinite();
        assertThat(r.maseReason()).isNull();
    }

    @Test
    void wapeAndMaseBothUndefinedCarryTheirOwnReasons() {
        // 8 flat weeks (MASE denominator 0), then a window without demand (ΣA = 0)
        double[] y = new double[21];
        java.util.Arrays.fill(y, 0, 8, 4);

        BacktestResult r = Backtest.run(ForecastMethod.MA4, new WeeklySeries(W, y));

        assertThat(r.points()).hasSize(13);
        assertThat(r.wape()).isNull();
        assertThat(r.bias()).isNull();
        assertThat(r.mase()).isNull();
        assertThat(r.reason()).isEqualTo(ForecastMetrics.NO_DEMAND_IN_BACKTEST);
        assertThat(r.maseReason()).isEqualTo(ForecastMetrics.MASE_NO_BASELINE);
    }

    @Test
    void maseUndefinedOnFlatHistory() {
        BacktestResult r = Backtest.run(ForecastMethod.SES, TestSeries.constant(20, 5));

        assertThat(r.wape()).isZero();
        assertThat(r.bias()).isZero();
        assertThat(r.sigmaE()).isZero();
        assertThat(r.mase()).isNull();
        assertThat(r.reason()).isNull();
        assertThat(r.maseReason()).isEqualTo(ForecastMetrics.MASE_NO_BASELINE);
        assertThat(r.alpha()).isEqualTo(0.1);

        BacktestPoint p = new BacktestPoint(W, 3, 2);
        BacktestResult oneWeekBefore = Backtest.evaluate(ForecastMethod.MA4, null, List.of(p), new double[] {4});
        assertThat(oneWeekBefore.mase()).isNull();
        assertThat(oneWeekBefore.wape()).isNotNull();
        assertThat(oneWeekBefore.reason()).isNull();
        assertThat(oneWeekBefore.maseReason()).isEqualTo(ForecastMetrics.MASE_NO_BASELINE);
        assertThat(Backtest.evaluate(ForecastMethod.MA4, null, List.of(p), new double[0]).maseReason())
                .isEqualTo(ForecastMetrics.MASE_NO_BASELINE);
    }

    @Test
    void backtestUsesOnlyThePast() {
        WeeklySeries s = TestSeries.noisySeasonal(120);
        double[] changed = s.values().clone();
        changed[119] *= 10;
        WeeklySeries s10 = new WeeklySeries(s.firstWeek(), changed);

        for (ForecastMethod m : ForecastMethod.values()) {
            BacktestResult a = Backtest.run(m, s);
            BacktestResult b = Backtest.run(m, s10);

            assertThat(a.points()).as(m.name()).hasSize(13);
            assertThat(b.points().stream().map(BacktestPoint::forecast).toList()).as(m.name())
                    .isEqualTo(a.points().stream().map(BacktestPoint::forecast).toList());
            assertThat(b.points().getLast().actual()).as(m.name()).isEqualTo(a.points().getLast().actual() * 10);
            assertThat(b.wape()).as(m.name()).isNotEqualTo(a.wape());
        }
    }

    /** Review M1: the forecast at origin t may use no week ≥ t — every such week is perturbed, per origin. */
    @Test
    void eachOriginIgnoresItsWeekAndEverythingAfter() {
        WeeklySeries s = TestSeries.noisySeasonal(120);

        for (ForecastMethod m : ForecastMethod.values()) {
            BacktestResult base = Backtest.run(m, s);
            for (int j = 0; j < base.points().size(); j++) {
                int t = 107 + j;
                double[] changed = s.values().clone();
                for (int i = t; i < changed.length; i++) {
                    changed[i] = changed[i] * 10 + 7;
                }
                BacktestResult perturbed = Backtest.run(m, new WeeklySeries(s.firstWeek(), changed));

                assertThat(perturbed.points().get(j).week()).isEqualTo(s.weekAt(t));
                assertThat(perturbed.points().get(j).forecast()).as("%s at origin %d", m, t)
                        .isEqualTo(base.points().get(j).forecast());
            }
        }
    }

    @Test
    void forecastAtOriginIsFittedOnThePrefix() {
        WeeklySeries s = TestSeries.noisySeasonal(120);
        BacktestResult r = Backtest.run(ForecastMethod.SES_SEASONAL, s);

        for (int j = 0; j < 13; j++) {
            int t = 107 + j;
            Fitted f = Forecasters.fit(ForecastMethod.SES_SEASONAL, s.prefix(t));
            assertThat(r.points().get(j).week()).isEqualTo(s.weekAt(t));
            assertThat(r.points().get(j).forecast()).isEqualTo(f.valueFor(s.weekAt(t)));
            assertThat(r.points().get(j).actual()).isEqualTo(s.values()[t]);
        }
        assertThat(Backtest.run(ForecastMethod.SBA, s).alpha()).isEqualTo(CrostonSba.ALPHA);
        assertThat(Backtest.run(ForecastMethod.MA4, s).alpha()).isNull();
    }
}
