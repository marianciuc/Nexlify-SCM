package com.marianciuc.nexifly.logistic.tariff;

import java.math.BigDecimal;
import java.util.List;

import com.marianciuc.nexifly.logistic.TestTypes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/** T-OPT-07/08 and the worked example of vault 21 §8 (ADR-025: m = 0.10, d_share = 0.5, ŝ = 0.25). */
class TariffCalculatorTest {

    private static final BigDecimal M = new BigDecimal("0.10");
    private static final BigDecimal D = new BigDecimal("0.5");
    private static final BigDecimal S = new BigDecimal("0.25");

    @Test
    void costFollowsFixedPlusKmPlusHours() {
        // S1 of the example: VAN, 60 km, 1.5 h → 120 + 66 + 82.5 = 268.50.
        assertThat(TariffCalculator.cost(TestTypes.van(), 60, 90)).isEqualByComparingTo("268.50");
        // consolidated trip: 110 km, 3.2 h → 120 + 121 + 176 = 417.00
        assertThat(TariffCalculator.cost(TestTypes.van(), 110, 192)).isEqualByComparingTo("417.00");
    }

    @Test
    void priceIs375PercentBelowSoloCost() {
        // T-OPT-08: (1 + 0.10)(1 − 0.5 · 0.25) = 0.9625.
        assertThat(TariffCalculator.price(new BigDecimal("1000.00"), M, D, S)).isEqualByComparingTo("962.50");
        assertThat(TariffCalculator.price(new BigDecimal("827.50"), M, D, S)).isEqualByComparingTo("796.47");
    }

    @ParameterizedTest
    @CsvSource({"-0.1, 0", "0.7, 0.5", "0.3, 0.3"})
    void forecastFillIsClampedToHalf(String in, String out) {
        assertThat(TariffCalculator.clamp(new BigDecimal(in))).isEqualByComparingTo(out);
    }

    @Test
    void savingsOfTheExampleRun() {
        BigDecimal solo = new BigDecimal("827.50");
        BigDecimal plan = new BigDecimal("417.00");

        assertThat(TariffCalculator.savings(solo, plan)).isEqualByComparingTo("410.50");
        assertThat(TariffCalculator.savingsShare(solo, plan)).isEqualTo(0.4961);
        // platform margin on the run: Σ P − C_trip = 796.47 − 417.00
        assertThat(TariffCalculator.margin(TariffCalculator.price(solo, M, D, S), plan)).isEqualByComparingTo("379.47");
    }

    @Test
    void allocationSumsToTripCostExactly() {
        // T-OPT-07 (property-like over several inputs, rounding remainder included).
        List<List<String>> cases = List.of(List.of("268.50", "318.00", "241.00"), List.of("1", "1", "1"),
                List.of("0.01", "999.99"), List.of("333.33", "333.33", "333.34", "12.07"));
        for (List<String> c : cases) {
            List<BigDecimal> solo = c.stream().map(BigDecimal::new).toList();
            List<BigDecimal> alloc = TariffCalculator.allocate(new BigDecimal("417.00"), solo);
            assertThat(alloc.stream().reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("417.00");
        }
        List<BigDecimal> example = TariffCalculator.allocate(new BigDecimal("417.00"),
                List.of(new BigDecimal("268.50"), new BigDecimal("318.00"), new BigDecimal("241.00")));
        assertThat(example.get(0)).isEqualByComparingTo("135.30");
    }

    @Test
    void overtimePremiumUsesTheEditableFactor() {
        var truck = TestTypes.truck();
        // 60 min overtime at × 1.5 → 30 premium minutes; at × 2 → 60 premium minutes (= one hour of cost_h)
        assertThat(TariffCalculator.overtimePremium(truck, TestTypes.crewRates().overtimePremiumMinutes(60)))
                .isEqualByComparingTo(truck.getRatePerHour().multiply(new BigDecimal("0.5")));
        var doubled = new com.marianciuc.nexifly.logistic.hos.CrewPlanner.Rates(BigDecimal.ZERO, BigDecimal.ZERO,
                new BigDecimal("2"));
        assertThat(TariffCalculator.overtimePremium(truck, doubled.overtimePremiumMinutes(60)))
                .isEqualByComparingTo(truck.getRatePerHour());
        assertThat(TariffCalculator.overtimePremium(truck, 0)).isEqualByComparingTo("0");
    }
}
