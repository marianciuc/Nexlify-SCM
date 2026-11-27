package com.marianciuc.nexifly.logistic.hos;

import java.math.BigDecimal;
import java.util.List;

import com.marianciuc.nexifly.logistic.TestTypes;
import com.marianciuc.nexifly.logistic.domain.Enums.CrewMode;
import com.marianciuc.nexifly.logistic.hos.CrewPlanner.Costs;
import com.marianciuc.nexifly.logistic.hos.CrewPlanner.Leg;
import com.marianciuc.nexifly.logistic.hos.CrewPlanner.PauseKind;
import com.marianciuc.nexifly.logistic.hos.CrewPlanner.Plan;
import com.marianciuc.nexifly.logistic.hos.CrewPlanner.Rules;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/** EU 561 remedies on a chain of legs: extended day, overnight (regular / reduced rest), double crew, infeasible. */
class CrewPlannerTest {

    private static final double H = 3600;
    private static final double OPEN = Double.MAX_VALUE;
    private static final Costs COSTS = Costs.of(new BigDecimal("70.00"), TestTypes.crewRates());

    private static Leg stop(double drivingH, double toH) {
        return new Leg(drivingH * H, 0, toH * H, 0);
    }

    @Test
    @DisplayName("solo day: 8 h of driving fits — one driver, one 45 min break, no extra cost")
    void soloFeasible() {
        Plan p = CrewPlanner.choose(0, List.of(new Leg(4 * H, 0, OPEN, 0), Leg.toDepot(4 * H)), Rules.eu561(), COSTS)
                .orElseThrow();

        assertThat(p.mode()).isEqualTo(CrewMode.SOLO);
        assertThat(p.ok()).isTrue();
        assertThat(p.rests()).isEmpty();
        assertThat(p.breakS()).isEqualTo(45 * 60);
        assertThat(p.extraCost(COSTS)).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("9.5 h of driving: an extended 10 h solo day beats an overnight rest (no allowance)")
    void extendedSoloDay() {
        List<Leg> legs = List.of(new Leg(4.75 * H, 0, OPEN, 0), Leg.toDepot(4.75 * H));

        assertThat(CrewPlanner.solo(0, legs, Rules.eu561()).limitExceeded()).isTrue();
        Plan p = CrewPlanner.remedy(0, legs, Rules.eu561(), COSTS).orElseThrow();

        assertThat(p.mode()).isEqualTo(CrewMode.SOLO);
        assertThat(p.extendedDays()).isEqualTo(1);
        assertThat(p.rests()).isEmpty();
        assertThat(p.extraCost(COSTS)).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("12 h of driving, delivery by 23:00: only a reduced 9 h rest (with an extended day) is on time")
    void reducedRestWhenRegularRestIsLate() {
        List<Leg> legs = List.of(stop(12, 23), Leg.toDepot(0));

        Plan p = CrewPlanner.remedy(0, legs, Rules.eu561(), COSTS).orElseThrow();

        assertThat(p.mode()).isEqualTo(CrewMode.OVERNIGHT_REST);
        assertThat(p.rests()).singleElement().satisfies(r -> {
            assertThat(r.kind()).isEqualTo(PauseKind.REDUCED_REST);
            assertThat(r.durationS()).isEqualTo(9 * H);
            assertThat(r.startS()).isCloseTo(11.5 * H, within(1.0));    // 10 h driving + 2 breaks
        });
        assertThat(p.reducedRests()).isEqualTo(1);
        assertThat(p.extendedDays()).isEqualTo(1);
        assertThat(p.visits().get(0).arrivalS()).isCloseTo(22.5 * H, within(1.0));
        assertThat(p.extraCost(COSTS)).isEqualByComparingTo(COSTS.rates().overnightAllowance());
        // the rest is not paid: work = 22.5 h elapsed − 9 h rest
        assertThat(p.workS()).isCloseTo(13.5 * H, within(1.0));
    }

    @Test
    @DisplayName("the service no longer fits into the 13 h duty day → the rest is taken at the stop, before it")
    void restAtStopBeforeService() {
        List<Leg> legs = List.of(new Leg(4 * H, 0, OPEN, 0), new Leg(4 * H, 0, OPEN, 5 * H), Leg.toDepot(1 * H));

        Plan p = CrewPlanner.simulate(0, legs, Rules.eu561(), CrewMode.OVERNIGHT_REST, false, false);

        assertThat(p.ok()).isTrue();
        assertThat(p.rests()).singleElement().satisfies(r -> {
            assertThat(r.atStop()).isTrue();
            assertThat(r.leg()).isEqualTo(1);
        });
        assertThat(p.visits().get(1).startS()).isCloseTo((8.75 + 11) * H, within(1.0));
    }

    @Test
    @DisplayName("more than the weekly 56 h of driving: no remedy")
    void weeklyLimit() {
        List<Leg> legs = List.of(new Leg(30 * H, 0, OPEN, 0), Leg.toDepot(30 * H));

        assertThat(CrewPlanner.remedy(0, legs, Rules.eu561(), COSTS)).isEmpty();
        assertThat(CrewPlanner.choose(0, legs, Rules.eu561(), COSTS)).isEmpty();
    }

    @Test
    @DisplayName("double crew: no stop breaks, second driver paid for the whole duty incl. overtime × 1.5")
    void doubleCrewCost() {
        List<Leg> legs = List.of(stop(10, 11), Leg.toDepot(2 * H));

        Plan p = CrewPlanner.remedy(0, legs, Rules.eu561(), COSTS).orElseThrow();

        assertThat(p.mode()).isEqualTo(CrewMode.DOUBLE_CREW);
        assertThat(p.pauses()).isEmpty();
        assertThat(p.elapsedS()).isCloseTo(12 * H, within(1.0));
        assertThat(p.overtimeS()).isCloseTo(2 * H, within(1.0));
        assertThat(p.extraCost(COSTS)).isEqualByComparingTo("585.00");          // 45 × (12 + 0.5 × 2)
        assertThat(p.timeCost(COSTS)).isEqualByComparingTo("1495.00");          // 70 × 13 + 585
    }

    @Test
    @DisplayName("editable rates: second driver 60 PLN/h and overtime × 2 change the double-crew cost")
    void doubleCrewCostFollowsRates() {
        List<Leg> legs = List.of(stop(10, 11), Leg.toDepot(2 * H));
        Costs custom = Costs.of(new BigDecimal("70.00"),
                new CrewPlanner.Rates(new BigDecimal("180.00"), new BigDecimal("60.00"), new BigDecimal("2.0")));

        Plan p = CrewPlanner.remedy(0, legs, Rules.eu561(), custom).orElseThrow();

        assertThat(p.mode()).isEqualTo(CrewMode.DOUBLE_CREW);
        assertThat(p.extraCost(custom)).isEqualByComparingTo("840.00");          // 60 × (12 + 1.0 × 2)
        assertThat(p.timeCost(custom)).isEqualByComparingTo("1820.00");          // 70 × 14 + 840
        assertThat(p.timeCost(custom)).isGreaterThan(p.timeCost(COSTS));
    }

    @Test
    @DisplayName("editable rates: the overnight allowance is the stored value, not a constant")
    void overnightAllowanceFollowsRates() {
        List<Leg> legs = List.of(stop(12, 23), Leg.toDepot(0));
        Costs custom = Costs.of(new BigDecimal("70.00"),
                new CrewPlanner.Rates(new BigDecimal("250.00"), new BigDecimal("45.00"), new BigDecimal("1.5")));

        Plan p = CrewPlanner.remedy(0, legs, Rules.eu561(), custom).orElseThrow();

        assertThat(p.mode()).isEqualTo(CrewMode.OVERNIGHT_REST);
        assertThat(p.extraCost(custom)).isEqualByComparingTo("250.00");
        assertThat(p.timeCost(custom).subtract(p.timeCost(COSTS))).isEqualByComparingTo("70.00");
    }

    @Test
    @DisplayName("rates: negative values, factor below 1 and nulls are rejected; premium minutes = overtime × (f − 1)")
    void ratesValidation() {
        BigDecimal ok = new BigDecimal("1.5");
        assertThatThrownBy(() -> new CrewPlanner.Rates(new BigDecimal("-1"), BigDecimal.TEN, ok))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CrewPlanner.Rates(BigDecimal.TEN, new BigDecimal("-0.01"), ok))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CrewPlanner.Rates(BigDecimal.TEN, BigDecimal.TEN, new BigDecimal("0.99")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CrewPlanner.Rates(null, BigDecimal.TEN, ok))
                .isInstanceOf(IllegalArgumentException.class);
        CrewPlanner.Rates zero = new CrewPlanner.Rates(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE);
        assertThat(zero.overtimePremiumMinutes(60)).isZero();
        assertThat(TestTypes.crewRates().overtimePremiumMinutes(60)).isEqualTo(30.0);
        assertThat(TestTypes.crewRates().overtimePremiumMinutes(-5)).isZero();
    }
}
