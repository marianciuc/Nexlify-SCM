package com.marianciuc.nexifly.analytics.forecast.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Spec §5.6 and §14.3. */
class SeasonalIndicesTest {

    private static final LocalDate START = LocalDate.of(2024, 12, 30);

    private static WeeklySeries example14_3Series(int weeks) {
        return TestSeries.generate(START, weeks, i -> switch (ForecastWeeks.monthOf(START.plusWeeks(i))) {
            case 5 -> 30.0;
            case 12 -> 8.0;
            default -> 20.2;
        });
    }

    @Test
    void example14_3() {
        double[] idx = SeasonalIndices.estimate(example14_3Series(104)).orElseThrow();

        assertThat(idx).hasSize(12);
        assertThat(idx[4]).isCloseTo(1.50, within(1e-9));
        assertThat(idx[11]).isCloseTo(0.40, within(1e-9));
        assertThat(idx[0]).isCloseTo(1.01, within(1e-9));
        assertThat(Arrays.stream(idx).average().orElseThrow()).isCloseTo(1.0, within(1e-9));
    }

    @Test
    void example14_3Forecast() {
        double[] idx = SeasonalIndices.estimate(example14_3Series(104)).orElseThrow();
        Fitted f = new Fitted(ForecastMethod.SES_SEASONAL, 0.2, 21.0, idx);

        assertThat(f.valueFor(LocalDate.of(2027, 5, 10))).isCloseTo(31.5, within(1e-9));
        assertThat(f.valueFor(LocalDate.of(2027, 12, 6))).isCloseTo(8.4, within(1e-9));
        assertThat(Round.q2(f.valueFor(LocalDate.of(2027, 12, 6)))).isEqualTo(8.4);
    }

    @Test
    void strengthLabels() {
        double[] strong = {1, 1, 1, 1, 1.5, 1, 1, 1, 1, 1, 1, 0.4};
        double[] weak = {1, 1, 1, 1, 1.4, 1, 1, 1, 1, 1, 1, 1.0};

        assertThat(SeasonalIndices.strength(strong)).isCloseTo(3.75, within(1e-12));
        assertThat(SeasonalIndices.label(ForecastMethod.SES_SEASONAL, strong)).isEqualTo("STRONG");
        assertThat(SeasonalIndices.label(ForecastMethod.SES_SEASONAL, weak)).isEqualTo("WEAK");
        assertThat(SeasonalIndices.label(ForecastMethod.SES, strong)).isEqualTo("NONE");
        assertThat(SeasonalIndices.label(ForecastMethod.SES_SEASONAL, null)).isEqualTo("NONE");
    }

    @Test
    void strengthIsFiniteWithAZeroMonth() {
        double[] off = {0, 1.2, 1.2, 1.2, 1.2, 1.1, 1.1, 1.0, 1.0, 1.0, 1.0, 1.0};

        assertThat(SeasonalIndices.strength(off)).isCloseTo(1.2 / SeasonalIndices.MIN_INDEX, within(1e-9));
    }

    @Test
    void under104WeeksIsEmptyWithShortHistory() {
        assertThat(SeasonalIndices.estimate(example14_3Series(103))).isEmpty();
        assertThat(SeasonalIndices.estimate(example14_3Series(104))).isPresent();

        ForecastOutcome out = ProductForecaster.forecast(example14_3Series(103), START.plusWeeks(102));
        assertThat(out.state()).isEqualTo("FORECAST");
        assertThat(out.seasonality()).isEqualTo("NONE");
        assertThat(out.seasonalityReason()).isEqualTo("SHORT_HISTORY");
        assertThat(out.seasonalIndices()).isNull();
    }

    @Test
    void usesTheLastFullYearsOnly() {
        // 130 weeks: the first 26 are huge, the last 104 are the §14.3 pattern
        WeeklySeries tail = example14_3Series(104);
        double[] v = new double[130];
        Arrays.fill(v, 0, 26, 1000);
        System.arraycopy(tail.values(), 0, v, 26, 104);
        // shift the start so the last 104 weeks keep their calendar months
        WeeklySeries s = new WeeklySeries(START.minusWeeks(26), v);

        double[] idx = SeasonalIndices.estimate(s).orElseThrow();

        assertThat(idx[4]).isCloseTo(1.50, within(1e-9));
        assertThat(idx[11]).isCloseTo(0.40, within(1e-9));
    }

    @Test
    void noDemandHasNoIndices() {
        assertThat(SeasonalIndices.estimate(TestSeries.constant(110, 0))).isEqualTo(Optional.empty());
    }

    @Test
    void nearZeroIndexMonthForecastsZero() {
        // January sells nothing, every other month 20: I(Jan) = 0 < 0.05, other months 20 / (220 / 12)
        WeeklySeries s = TestSeries.generate(START, 104,
                i -> ForecastWeeks.monthOf(START.plusWeeks(i)) == 1 ? 0 : 20);

        Fitted f = Forecasters.fit(ForecastMethod.SES_SEASONAL, s);

        assertThat(f.seasonal()[0]).isZero();
        assertThat(f.level()).isCloseTo(220.0 / 12, within(1e-9));
        assertThat(f.valueFor(LocalDate.of(2027, 1, 11))).isZero();
        assertThat(f.valueFor(LocalDate.of(2027, 2, 8))).isCloseTo(20.0, within(1e-9));
    }

    @Test
    void fittedEqualityComparesIndices() {
        Fitted a = new Fitted(ForecastMethod.SES_SEASONAL, 0.2, 21.0, new double[] {1, 2});
        Fitted b = new Fitted(ForecastMethod.SES_SEASONAL, 0.2, 21.0, new double[] {1, 2});

        assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
        assertThat(a.toString()).contains("[1.0, 2.0]");
        assertThat(a).isNotEqualTo(new Fitted(ForecastMethod.SES_SEASONAL, 0.2, 21.0, new double[] {1, 3}));
        assertThat(a).isNotEqualTo(new Fitted(ForecastMethod.SES, 0.2, 21.0, new double[] {1, 2}));
        assertThat(a).isNotEqualTo(new Fitted(ForecastMethod.SES_SEASONAL, 0.3, 21.0, new double[] {1, 2}));
        assertThat(a).isNotEqualTo(new Fitted(ForecastMethod.SES_SEASONAL, 0.2, 22.0, new double[] {1, 2}));
        assertThat(a).isNotEqualTo("x");
    }

    @Test
    void flatMethodsIgnoreTheCalendar() {
        Fitted f = new Fitted(ForecastMethod.MA4, null, 4.5, null);

        assertThat(f.valueFor(LocalDate.of(2027, 5, 10))).isEqualTo(4.5);
        assertThat(new Fitted(ForecastMethod.SES_SEASONAL, 0.1, 3.0, null).valueFor(LocalDate.of(2027, 5, 10)))
                .isEqualTo(3.0);
    }
}
