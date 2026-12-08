package com.marianciuc.nexifly.analytics.forecast.domain;

import static com.marianciuc.nexifly.analytics.forecast.domain.ForecastMethod.MA4;
import static com.marianciuc.nexifly.analytics.forecast.domain.ForecastMethod.SBA;
import static com.marianciuc.nexifly.analytics.forecast.domain.ForecastMethod.SES;
import static com.marianciuc.nexifly.analytics.forecast.domain.ForecastMethod.SES_SEASONAL;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Spec §5.5 (candidates) and §5.7 (choice). */
class MethodSelectorTest {

    private static BacktestResult result(ForecastMethod m, Double wape) {
        return new BacktestResult(m, null, List.of(), wape, wape == null ? null : 0.0, null, 1.0,
                wape == null ? ForecastMetrics.NO_DEMAND_IN_BACKTEST : null, ForecastMetrics.MASE_NO_BASELINE);
    }

    @Test
    void candidatesFollowClass() {
        assertThat(MethodSelector.candidates(DemandClass.INTERMITTENT, 60)).containsExactly(MA4, SBA);
        assertThat(MethodSelector.candidates(DemandClass.LUMPY, 200)).containsExactly(MA4, SBA);
        assertThat(MethodSelector.candidates(DemandClass.SMOOTH, 60)).containsExactly(MA4, SES);
        assertThat(MethodSelector.candidates(DemandClass.SMOOTH, 110)).containsExactly(MA4, SES, SES_SEASONAL);
        assertThat(MethodSelector.candidates(DemandClass.ERRATIC, 104)).containsExactly(MA4, SES, SES_SEASONAL);
        assertThat(MethodSelector.candidates(DemandClass.ERRATIC, 103)).containsExactly(MA4, SES);
    }

    @Test
    void tieWithinHalfPointPicksSimpler() {
        assertThat(MethodSelector.choose(List.of(result(MA4, 0.2000), result(SES, 0.1960)))).isEqualTo(MA4);
        assertThat(MethodSelector.choose(List.of(result(MA4, 0.2000), result(SES, 0.1949)))).isEqualTo(SES);
        assertThat(MethodSelector.choose(List.of(result(MA4, 0.30), result(SES, 0.2010), result(SES_SEASONAL, 0.1980))))
                .isEqualTo(SES);
        // an undefined WAPE never wins
        assertThat(MethodSelector.choose(List.of(result(MA4, null), result(SBA, 0.9)))).isEqualTo(SBA);
    }

    @Test
    void noDefinedWapeFallsBackToMa4() {
        assertThat(MethodSelector.choose(List.of(result(SBA, null), result(MA4, null)))).isEqualTo(MA4);

        WeeklySeries s = TestSeries.constant(11, 3);
        Selection sel = MethodSelector.select(s, DemandClassifier.classify(s.values()));

        assertThat(sel.method()).isEqualTo(MA4);
        assertThat(sel.alpha()).isNull();
        assertThat(sel.chosen().reason()).isEqualTo(Backtest.TOO_FEW_WEEKS);
        assertThat(sel.candidates()).extracting(BacktestResult::method).containsExactly(MA4, SES);
        assertThat(sel.baselineWape()).isNull();
        assertThat(sel.fitted()).isEqualTo(new Fitted(MA4, null, 3.0, null));
    }

    @Test
    void seasonalWinsOnSeasonalSeries() {
        WeeklySeries s = TestSeries.seasonal(156);
        Classification c = DemandClassifier.classify(s.values());

        Selection sel = MethodSelector.select(s, c);

        assertThat(c.demandClass()).isEqualTo(DemandClass.SMOOTH);
        assertThat(sel.candidates()).extracting(BacktestResult::method).containsExactly(MA4, SES, SES_SEASONAL);
        assertThat(sel.method()).isEqualTo(SES_SEASONAL);
        assertThat(sel.chosen().method()).isEqualTo(SES_SEASONAL);
        assertThat(Round.r4(sel.chosen().wape())).isZero();
        assertThat(sel.baselineWape()).isGreaterThan(0.01);
        assertThat(sel.fitted().method()).isEqualTo(SES_SEASONAL);
        assertThat(sel.fitted().seasonal()).hasSize(12);
        assertThat(sel.alpha()).isEqualTo(sel.fitted().alpha());
    }

    @Test
    void intermittentSeriesUsesSba() {
        double[] y = new double[40];
        for (int i = 0; i < y.length; i += 4) {
            y[i] = 5 + (i % 8 == 0 ? 1 : 0);
        }
        WeeklySeries s = new WeeklySeries(TestSeries.MON_2024_01_01, y);

        Selection sel = MethodSelector.select(s, DemandClassifier.classify(y));

        assertThat(sel.candidates()).extracting(BacktestResult::method).containsExactly(MA4, SBA);
        assertThat(sel.chosen().method()).isEqualTo(sel.method());
        assertThat(sel.fitted().method()).isEqualTo(sel.method());
    }
}
