package com.marianciuc.nexifly.logistic.ops;

import java.math.BigDecimal;
import java.util.Map;

import com.marianciuc.nexifly.commons.money.Money;
import com.marianciuc.nexifly.logistic.TestTypes;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.tariff.SoloCostEstimator;
import com.marianciuc.nexifly.logistic.tariff.TariffCalculator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** T-LOGX-01 (vault 38 §2.3, §10): quote breakdown on the worked example — 150 min, C_solo 619,50, P 596,27. */
class QuoteBreakdownTest {

    private static final BigDecimal M = new BigDecimal("0.10");
    private static final BigDecimal D_SHARE = new BigDecimal("0.5");
    private static final BigDecimal S_HAT = new BigDecimal("0.25");

    /** TRUCK_12T with the example's rates (fixed 250, 2,30 PLN/km, 65 PLN/h). */
    private static VehicleTypeEn truck() {
        return TestTypes.type("TRUCK_12T", "TRUCK", 6000, 15, 7200, 2450, 2500, 44.1, "250.00", "2.30", "65.00", 2);
    }

    private static DepotEn depot() {
        DepotEn d = new DepotEn();
        d.setCode("SZC");
        return d;
    }

    private static String amount(Object money) {
        return ((Money) money).amount().toPlainString();
    }

    @Test
    @DisplayName("T-LOGX-01: 90 km / 105 min driving, 4 HU → 150 min, C_solo 619.50, P 596.27, no break")
    void T_LOGX_01_workedExample() {
        // depot → SZC1 25 km / 30 min, SZC1 → buyer 45 km / 50 min, buyer → depot 20 km / 25 min
        SoloCostEstimator.Estimate est = SoloCostEstimator.compose(truck(), depot(), 4,
                new double[]{25, 45, 20}, new double[]{30, 50, 25}, MatrixSource.GRAPHHOPPER,
                TestTypes.crewRates());
        BigDecimal price = TariffCalculator.price(est.cost(), M, D_SHARE, S_HAT);

        Map<String, Object> b = QuoteService.breakdown(est, 4, 3200, M, D_SHARE, S_HAT, price);

        assertThat(est.totalMinutes()).isEqualTo(150);
        assertThat(est.cost()).isEqualByComparingTo("619.50");
        assertThat(price).isEqualByComparingTo("596.27");
        assertThat(b).containsEntry("vehicleType", "TRUCK_12T").containsEntry("handlingUnits", 4)
                .containsEntry("weightKg", 3200.0).containsEntry("distanceKm", 90.0)
                .containsEntry("driveMin", 105).containsEntry("loadMin", 23).containsEntry("unloadMin", 18)
                .containsEntry("checkInMin", 4).containsEntry("breakMin", 0).containsEntry("totalMin", 150)
                .containsEntry("withinDailyLimits", true);
        @SuppressWarnings("unchecked")
        Map<String, Object> cost = (Map<String, Object>) b.get("costSolo");
        assertThat(amount(cost.get("fixed"))).isEqualTo("250.00");
        assertThat(amount(cost.get("distance"))).isEqualTo("207.00");
        assertThat(amount(cost.get("time"))).isEqualTo("162.50");
        assertThat(amount(cost.get("total"))).isEqualTo("619.50");
        @SuppressWarnings("unchecked")
        Map<String, Object> tariff = (Map<String, Object>) b.get("tariff");
        assertThat((BigDecimal) tariff.get("factor")).isEqualByComparingTo("0.9625");
        assertThat(amount(b.get("margin"))).isEqualTo("61.95");
        assertThat(amount(b.get("consolidationDiscount"))).isEqualTo("85.18");   // 681.45 − 596.27
    }

    @Test
    @DisplayName("T-LOGX-01: long solo trip (5 h driving) gets a 45 min break, paid as shift time")
    void T_LOGX_01_breakInBreakdown() {
        SoloCostEstimator.Estimate est = SoloCostEstimator.compose(truck(), depot(), 4,
                new double[]{60, 250, 40}, new double[]{60, 200, 40}, MatrixSource.GRAPHHOPPER,
                TestTypes.crewRates());

        Map<String, Object> b = QuoteService.breakdown(est, 4, 3200, M, D_SHARE, S_HAT,
                TariffCalculator.price(est.cost(), M, D_SHARE, S_HAT));

        assertThat(b).containsEntry("driveMin", 300).containsEntry("breakMin", 45).containsEntry("totalMin", 390);
        // 250 + 350 × 2.30 + 6.5 h × 65 = 250 + 805 + 422.50
        assertThat(est.cost()).isEqualByComparingTo("1477.50");
    }
}
