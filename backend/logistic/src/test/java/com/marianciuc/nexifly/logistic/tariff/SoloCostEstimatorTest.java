package com.marianciuc.nexifly.logistic.tariff;

import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.logistic.TestTypes;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.Enums.CrewMode;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.hos.CrewPlanner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** C_solo beyond the solo day: the quote is priced with the EU 561 remedy instead of a one-day solo trip. */
class SoloCostEstimatorTest {

    private static final VehicleTypeEn TRUCK = TestTypes.truck();

    private static DepotEn depot() {
        DepotEn d = new DepotEn();
        d.setCode("SZC");
        return d;
    }

    @Test
    @DisplayName("solo day: SOLO, no rest, no crew extra")
    void soloWithinLimits() {
        SoloCostEstimator.Estimate est = SoloCostEstimator.compose(TRUCK, depot(), 4, new double[]{25, 45, 20},
                new double[]{30, 50, 25}, MatrixSource.GRAPHHOPPER);

        assertThat(est.withinDailyLimits()).isTrue();
        assertThat(est.crewMode()).isEqualTo(CrewMode.SOLO);
        assertThat(est.restMinutes()).isZero();
        assertThat(est.crewExtraCost()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("15 h of driving: overnight rest — 11 h rest in the transit time, not paid, + overnight allowance")
    void overnightQuote() {
        SoloCostEstimator.Estimate est = SoloCostEstimator.compose(TRUCK, depot(), 4, new double[]{60, 600, 600},
                new double[]{60, 420, 420}, MatrixSource.GRAPHHOPPER);

        assertThat(est.withinDailyLimits()).isFalse();
        assertThat(est.crewMode()).isEqualTo(CrewMode.OVERNIGHT_REST);
        assertThat(est.restMinutes()).isEqualTo(660);
        assertThat(est.crewExtraCost()).isEqualByComparingTo(CrewPlanner.Costs.OVERNIGHT_ALLOWANCE);
        double paid = est.totalMinutes() - est.restMinutes();
        assertThat(est.cost()).isEqualByComparingTo(TariffCalculator.cost(TRUCK, 1260, paid)
                .add(CrewPlanner.Costs.OVERNIGHT_ALLOWANCE));
        assertThat(est.breakMinutes()).isGreaterThanOrEqualTo(90);
    }

    @Test
    @DisplayName("no remedy (> 56 h driving): HOURS_OF_SERVICE_INFEASIBLE")
    void infeasibleQuote() {
        assertThatThrownBy(() -> SoloCostEstimator.compose(TRUCK, depot(), 4, new double[]{100, 3000, 3000},
                new double[]{60, 1800, 1800}, MatrixSource.FALLBACK))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("EU 561");
    }
}
