package com.marianciuc.nexifly.analytics.forecast.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.IntToDoubleFunction;
import org.junit.jupiter.api.Test;

/** Spec §5.9, §14.4 and decision 6. */
class ReplenishmentTest {

    private static final IntToDoubleFunction FLAT_40 = h -> 40.0;

    private static LeadTime lead(double days, double sd) {
        return new LeadTime(days, sd, LeadTimeSource.OBSERVED_PRODUCT, UUID.randomUUID(), "S", List.of());
    }

    private static ReplenishmentInput in(IntToDoubleFunction f, int available, int onOrder) {
        return new ReplenishmentInput(ForecastOutcome.FORECAST, f, 12.0, 15.0, lead(10, 2), ServiceLevel.P95, 2, 12,
                90, available, onOrder, new BigDecimal("12.50"), 5, false);
    }

    @Test
    void example14_4OrderNow() {
        ReplenishmentPlan p = Replenishment.compute(in(FLAT_40, 60, 0));

        assertThat(Round.r4(p.dlt())).isEqualTo(57.1429);
        assertThat(p.safetyStock()).isCloseTo(30.1662, within(0.0001));
        assertThat(p.reorderPoint()).isEqualTo(88);
        assertThat(p.orderUpTo()).isEqualTo(168);
        assertThat(p.position()).isEqualTo(60);
        assertThat(p.status()).isEqualTo(ReplenishmentStatus.ORDER_NOW);
        assertThat(p.suggestedQty()).isEqualTo(108);
        assertThat(p.d()).isCloseTo(40.0, within(1e-9));
        assertThat(p.sigmaESource()).isEqualTo("BACKTEST");
        assertThat(p.z()).isEqualTo(1.6449);
    }

    @Test
    void example14_4Overstock() {
        ReplenishmentPlan p = Replenishment.compute(in(FLAT_40, 900, 0));

        assertThat(p.status()).isEqualTo(ReplenishmentStatus.OVERSTOCK);
        assertThat(p.excessQty()).isEqualTo(282);
        assertThat(p.excessValue()).isEqualByComparingTo("3525.00");
        assertThat(p.excessValue().scale()).isEqualTo(2);
        assertThat(p.suggestedQty()).isZero();
        assertThat(p.coverWeeks()).isCloseTo(22.5, within(1e-9));
    }

    @Test
    void example14_4OrderSoonBand() {
        assertThat(Replenishment.compute(in(FLAT_40, 88, 0)).status()).isEqualTo(ReplenishmentStatus.ORDER_NOW);
        assertThat(Replenishment.compute(in(FLAT_40, 89, 0)).status()).isEqualTo(ReplenishmentStatus.ORDER_SOON);
        assertThat(Replenishment.compute(in(FLAT_40, 128, 0)).status()).isEqualTo(ReplenishmentStatus.ORDER_SOON);
        assertThat(Replenishment.compute(in(FLAT_40, 129, 0)).status()).isEqualTo(ReplenishmentStatus.OK);
        // on-order counts into the position
        assertThat(Replenishment.compute(in(FLAT_40, 30, 58)).status()).isEqualTo(ReplenishmentStatus.ORDER_NOW);
    }

    @Test
    void zTable() {
        assertThat(ServiceLevel.P90.z()).isEqualTo(1.2816);
        assertThat(ServiceLevel.P95.z()).isEqualTo(1.6449);
        assertThat(ServiceLevel.P975.z()).isEqualTo(1.9600);
        assertThat(ServiceLevel.P99.z()).isEqualTo(2.3263);
        assertThat(ServiceLevel.of(new BigDecimal("0.95"))).contains(ServiceLevel.P95);
        assertThat(ServiceLevel.of(new BigDecimal("0.975"))).contains(ServiceLevel.P975);
        assertThat(ServiceLevel.of(new BigDecimal("0.900"))).contains(ServiceLevel.P90);
        assertThat(ServiceLevel.of(new BigDecimal("0.99"))).contains(ServiceLevel.P99);
        assertThat(ServiceLevel.of(new BigDecimal("0.96"))).isEqualTo(Optional.empty());
        assertThat(ServiceLevel.of(null)).isEmpty();
    }

    @Test
    void dltWithFractionalLastWeekOnSeasonalPath() {
        IntToDoubleFunction path = h -> h * 10.0;
        ReplenishmentInput in = new ReplenishmentInput(ForecastOutcome.FORECAST, path, 0.0, 0.0, lead(17.5, 0),
                ServiceLevel.P95, 2, 12, 90, 0, 0, null, 5, false);
        ReplenishmentPlan p = Replenishment.compute(in);
        assertThat(p.dlt()).isCloseTo(45.0, within(1e-9));
        assertThat(p.d()).isCloseTo(18.0, within(1e-9));
        // S adds the window (2.5, 4.5]: 0.5*30 + 40 + 0.5*50 = 80 -> 45 + 80
        assertThat(p.orderUpTo()).isEqualTo(125);
    }

    @Test
    void sigmaFallsBackToSalesSd() {
        ReplenishmentInput base = in(FLAT_40, 60, 0);
        ReplenishmentInput noBacktest = new ReplenishmentInput(base.forecastState(), base.forecastOfWeek(), null, 12.0,
                base.lead(), base.level(), 2, 12, 90, 60, 0, base.avgUnitCost(), 5, false);
        ReplenishmentPlan p = Replenishment.compute(noBacktest);
        assertThat(p.sigmaESource()).isEqualTo("SALES_SD");
        assertThat(p.sigmaEUsed()).isEqualTo(12.0);
        assertThat(p.safetyStock()).isCloseTo(30.1662, within(0.0001));
    }

    @Test
    void zeroDemandNeverOrders() {
        ReplenishmentPlan p = Replenishment.compute(in(h -> 0.0, 0, 0));
        assertThat(p.status()).isEqualTo(ReplenishmentStatus.OK);
        assertThat(p.suggestedQty()).isZero();
        assertThat(p.coverWeeks()).isNull();
        assertThat(p.excessQty()).isNull();
        assertThat(Double.isFinite(p.d())).isTrue();
    }

    @Test
    void noDemandWithStockIsDead() {
        ReplenishmentInput base = in(h -> 0.0, 10, 0);
        ReplenishmentInput in = new ReplenishmentInput(ForecastOutcome.NO_DEMAND, base.forecastOfWeek(), null, 0.0,
                base.lead(), base.level(), 2, 12, 90, 10, 0, base.avgUnitCost(), null, false);
        assertThat(Replenishment.compute(in).status()).isEqualTo(ReplenishmentStatus.DEAD);
        assertThat(Replenishment.compute(in).suggestedQty()).isZero();
        ReplenishmentInput empty = new ReplenishmentInput(ForecastOutcome.NO_DEMAND, base.forecastOfWeek(), null, 0.0,
                base.lead(), base.level(), 2, 12, 90, 0, 0, base.avgUnitCost(), null, false);
        assertThat(Replenishment.compute(empty).status()).isEqualTo(ReplenishmentStatus.OK);
    }

    @Test
    void deadBoundary() {
        assertThat(Replenishment.compute(withDays(89)).status()).isNotEqualTo(ReplenishmentStatus.DEAD);
        assertThat(Replenishment.compute(withDays(90)).status()).isEqualTo(ReplenishmentStatus.DEAD);
        assertThat(Replenishment.compute(withDays(90)).suggestedQty()).isZero();
    }

    @Test
    void deadWithDemandAndLowPositionNeverSuggestsBuying() {
        ReplenishmentInput b = in(FLAT_40, 10, 0);
        ReplenishmentInput dead = new ReplenishmentInput(b.forecastState(), b.forecastOfWeek(), b.sigmaE(),
                b.salesSd(), b.lead(), b.level(), 2, 12, 90, 10, 0, b.avgUnitCost(), 90, false);
        ReplenishmentPlan p = Replenishment.compute(dead);
        assertThat(p.status()).isEqualTo(ReplenishmentStatus.DEAD);
        assertThat(p.orderUpTo()).isGreaterThan(p.position());
        assertThat(p.suggestedQty()).isZero();
    }

    private static ReplenishmentInput withDays(int days) {
        ReplenishmentInput b = in(FLAT_40, 500, 0);
        return new ReplenishmentInput(b.forecastState(), b.forecastOfWeek(), b.sigmaE(), b.salesSd(), b.lead(),
                b.level(), 2, 12, 90, 500, 0, b.avgUnitCost(), days, false);
    }

    @Test
    void excludedAndNoHistoryCarryNoNumbers() {
        ReplenishmentInput b = in(FLAT_40, 60, 0);
        ReplenishmentInput excluded = new ReplenishmentInput(b.forecastState(), b.forecastOfWeek(), 12.0, 15.0,
                b.lead(), b.level(), 2, 12, 90, 60, 0, b.avgUnitCost(), 5, true);
        ReplenishmentInput noHistory = new ReplenishmentInput(ForecastOutcome.NO_HISTORY, b.forecastOfWeek(), 12.0,
                15.0, b.lead(), b.level(), 2, 12, 90, 60, 0, b.avgUnitCost(), 5, false);
        for (ReplenishmentPlan p : List.of(Replenishment.compute(excluded), Replenishment.compute(noHistory))) {
            assertThat(p.d()).isZero();
            assertThat(p.dlt()).isZero();
            assertThat(p.safetyStock()).isZero();
            assertThat(p.reorderPoint()).isZero();
            assertThat(p.orderUpTo()).isZero();
            assertThat(p.suggestedQty()).isZero();
            assertThat(p.coverWeeks()).isNull();
            assertThat(p.excessQty()).isNull();
        }
        assertThat(Replenishment.compute(excluded).status()).isEqualTo(ReplenishmentStatus.EXCLUDED);
        assertThat(Replenishment.compute(noHistory).status()).isEqualTo(ReplenishmentStatus.NO_HISTORY);
    }

    @Test
    void coverEqualToThresholdIsNotOverstock() {
        // flat 10/week, L = 7 days (1 week), R = 2, overstock 12 -> threshold 150 exactly
        ReplenishmentInput at = new ReplenishmentInput(ForecastOutcome.FORECAST, h -> 10.0, 0.0, 0.0, lead(7, 0),
                ServiceLevel.P95, 2, 12, 90, 150, 0, new BigDecimal("1.00"), 1, false);
        ReplenishmentInput over = new ReplenishmentInput(ForecastOutcome.FORECAST, h -> 10.0, 0.0, 0.0, lead(7, 0),
                ServiceLevel.P95, 2, 12, 90, 151, 0, new BigDecimal("1.00"), 1, false);
        assertThat(Replenishment.compute(at).status()).isEqualTo(ReplenishmentStatus.OK);
        ReplenishmentPlan p = Replenishment.compute(over);
        assertThat(p.status()).isEqualTo(ReplenishmentStatus.OVERSTOCK);
        assertThat(p.excessQty()).isEqualTo(1);
    }
}
