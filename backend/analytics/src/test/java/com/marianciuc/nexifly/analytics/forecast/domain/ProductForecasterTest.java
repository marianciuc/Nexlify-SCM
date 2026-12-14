package com.marianciuc.nexifly.analytics.forecast.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Spec §5.4 (special states), §5.5 (80 % interval), §5.6 (labels), determinism. */
class ProductForecasterTest {

    private static final LocalDate AS_OF = LocalDate.of(2026, 11, 30);

    private static WeeklySeries endingAt(LocalDate asOf, double... values) {
        return new WeeklySeries(asOf.minusWeeks(values.length - 1L), values);
    }

    @Test
    void noHistoryAtSevenWeeksForecastAtEight() {
        ForecastOutcome seven = ProductForecaster.forecast(endingAt(AS_OF, 5, 5, 5, 5, 5, 5, 5), AS_OF);
        assertThat(seven.state()).isEqualTo(ForecastOutcome.NO_HISTORY);
        assertThat(seven.classification()).isNull();
        assertThat(seven.selection()).isNull();
        assertThat(seven.path()).isEmpty();

        ForecastOutcome never = ProductForecaster.forecast(endingAt(AS_OF), AS_OF);
        assertThat(never.state()).isEqualTo(ForecastOutcome.NO_HISTORY);

        ForecastOutcome eight = ProductForecaster.forecast(endingAt(AS_OF, 5, 5, 5, 5, 5, 5, 5, 5), AS_OF);
        assertThat(eight.state()).isEqualTo(ForecastOutcome.FORECAST);
        assertThat(eight.selection().method()).isEqualTo(ForecastMethod.MA4);
        assertThat(eight.selection().chosen().reason()).isEqualTo(Backtest.TOO_FEW_WEEKS);
        assertThat(eight.path()).hasSize(12)
                .allSatisfy(p -> {
                    assertThat(p.value()).isEqualTo(5.0);
                    assertThat(p.lo80()).isEqualTo(5.0);
                    assertThat(p.hi80()).isEqualTo(5.0);
                });
    }

    @Test
    void noDemandAfter26QuietWeeks() {
        double[] y = new double[40];
        for (int i = 0; i < 14; i++) {
            y[i] = 3;
        }
        ForecastOutcome quiet = ProductForecaster.forecast(endingAt(AS_OF, y), AS_OF);
        assertThat(quiet.state()).isEqualTo(ForecastOutcome.NO_DEMAND);
        assertThat(quiet.path()).isEmpty();
        assertThat(quiet.seasonality()).isEqualTo("NONE");

        y[14] = 1; // the last sale 25 weeks before the end
        ForecastOutcome sold = ProductForecaster.forecast(endingAt(AS_OF, y), AS_OF);
        assertThat(sold.state()).isEqualTo(ForecastOutcome.FORECAST);
    }

    @Test
    void pathIsTwelveWeeksFromNextMondayWithNonNegativeBounds() {
        double[] y = new double[30];
        for (int i = 0; i < y.length; i++) {
            y[i] = i % 3 == 0 ? 0 : 2 + (i % 5) * 3;
        }

        ForecastOutcome out = ProductForecaster.forecast(endingAt(AS_OF, y), AS_OF);

        List<ForecastPoint> path = out.path();
        assertThat(out.state()).isEqualTo(ForecastOutcome.FORECAST);
        assertThat(path).hasSize(12);
        assertThat(path.getFirst().week()).isEqualTo(LocalDate.of(2026, 12, 7));
        assertThat(path.getLast().week()).isEqualTo(LocalDate.of(2027, 2, 22));
        assertThat(path).allSatisfy(p -> {
            assertThat(p.lo80()).isGreaterThanOrEqualTo(0).isLessThanOrEqualTo(p.value());
            assertThat(p.hi80()).isGreaterThanOrEqualTo(p.value());
        });
        assertThat(path.getLast().lo80()).isZero();
        double sigma = out.selection().chosen().sigmaE();
        assertThat(path.get(3).hi80() - path.get(3).value()).isCloseTo(1.2816 * sigma * 2, within(0.011));
    }

    @Test
    void forecastPathRoundsAndClampsAtZero() {
        Fitted f = new Fitted(ForecastMethod.SES, 0.2, 10.72704, null);

        List<ForecastPoint> path = ForecastPath.of(f, AS_OF.plusWeeks(1), 10.0, 2);

        assertThat(path).containsExactly(
                new ForecastPoint(AS_OF.plusWeeks(1), 10.73, 0.0, 23.54),
                new ForecastPoint(AS_OF.plusWeeks(2), 10.73, 0.0, 28.85));
        assertThat(ForecastPath.of(f, AS_OF.plusWeeks(1), null, 1))
                .containsExactly(new ForecastPoint(AS_OF.plusWeeks(1), 10.73, 10.73, 10.73));
    }

    @Test
    void seasonalSeriesIsLabelledStrong() {
        WeeklySeries s = TestSeries.seasonal(156);

        ForecastOutcome out = ProductForecaster.forecast(s, s.weekAt(155));

        assertThat(out.selection().method()).isEqualTo(ForecastMethod.SES_SEASONAL);
        assertThat(out.seasonality()).isEqualTo("STRONG");
        assertThat(out.seasonalityReason()).isNull();
        assertThat(out.seasonalIndices()).hasSize(12);
    }

    @Test
    void sameInputSameOutput() {
        WeeklySeries s = TestSeries.noisySeasonal(120);

        ForecastOutcome a = ProductForecaster.forecast(s, s.weekAt(119));
        ForecastOutcome b = ProductForecaster.forecast(new WeeklySeries(s.firstWeek(), s.values().clone()), s.weekAt(119));

        assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
        assertThat(a.toString()).isEqualTo(b.toString());
        assertThat(java.util.Arrays.equals(a.seasonalIndices(), b.seasonalIndices())).isTrue();
        assertThat(java.util.Arrays.equals(a.selection().fitted().seasonal(), b.selection().fitted().seasonal()))
                .isTrue();
        for (int i = 0; i < a.path().size(); i++) {
            assertThat(Double.compare(a.path().get(i).value(), b.path().get(i).value())).isZero();
            assertThat(Double.compare(a.path().get(i).lo80(), b.path().get(i).lo80())).isZero();
            assertThat(Double.compare(a.path().get(i).hi80(), b.path().get(i).hi80())).isZero();
        }
        assertThat(a).isNotEqualTo(ProductForecaster.forecast(TestSeries.noisySeasonal(119), s.weekAt(118)));
        assertThat(a).isNotEqualTo("x");
    }
}
