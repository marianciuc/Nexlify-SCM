package com.marianciuc.nexifly.logistic.tariff;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.MutableClock;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import com.marianciuc.nexifly.logistic.domain.Enums.RunStatus;
import com.marianciuc.nexifly.logistic.domain.PlanningRunEn;
import com.marianciuc.nexifly.logistic.domain.repo.PlanningRunRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** ADR-025 tariff parameters: m and d_share from config, ŝ = 28-day average savings of approved GraphHopper runs. */
class TariffServiceTest {

    private static final UUID CARRIER = UUID.randomUUID();
    // 2026-11-26 15:05 Warsaw
    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-26T14:05:00Z"));
    private final PlanningRunRepository runs = mock(PlanningRunRepository.class);
    private final LogisticsProperties props = new LogisticsProperties(CARRIER, new LogisticsProperties.Tariff(
            new BigDecimal("0.12"), new BigDecimal("0.4"), null), null, null, null, null);
    private final TariffService service = new TariffService(props, runs, clock);

    private static PlanningRunEn run(MatrixSource source, String solo, String plan) {
        PlanningRunEn r = new PlanningRunEn();
        r.setMatrixSource(source);
        r.setSoloCost(new BigDecimal(solo));
        r.setPlanCost(new BigDecimal(plan));
        return r;
    }

    private void recent(PlanningRunEn... list) {
        when(runs.findByCarrierCompanyIdAndStatusAndDeliveryDateBetweenOrderByDeliveryDate(CARRIER, RunStatus.APPROVED,
                LocalDate.of(2026, 10, 29), LocalDate.of(2026, 11, 27))).thenReturn(List.of(list));
    }

    @Test
    @DisplayName("m and d_share come from the configuration; ŝ defaults to 0.25 until there are runs")
    void defaults() {
        recent();

        assertThat(service.margin()).isEqualByComparingTo("0.12");
        assertThat(service.dShare()).isEqualByComparingTo("0.4");
        assertThat(service.forecastFill(CARRIER)).isEqualByComparingTo("0.25");
        verify(runs).findByCarrierCompanyIdAndStatusAndDeliveryDateBetweenOrderByDeliveryDate(CARRIER,
                RunStatus.APPROVED, LocalDate.of(2026, 10, 29), LocalDate.of(2026, 11, 27));
    }

    @Test
    @DisplayName("ŝ = mean savings share of GraphHopper runs with a solo cost (FALLBACK and empty runs ignored)")
    void averageOfGraphHopperRuns() {
        recent(run(MatrixSource.GRAPHHOPPER, "1000", "700"),      // 0.30
                run(MatrixSource.GRAPHHOPPER, "500", "400"),        // 0.20
                run(MatrixSource.FALLBACK, "1000", "100"),          // 0.90, not counted (ADR-013)
                run(MatrixSource.GRAPHHOPPER, "0", "0"));           // no solo cost, not counted

        assertThat(service.forecastFill(CARRIER)).isEqualByComparingTo("0.25");
        assertThat(service.price(CARRIER, new BigDecimal("1000.00")))
                // 1000 · 1.12 · (1 − 0.4 · 0.25) = 1008.00
                .isEqualByComparingTo("1008.00");
    }

    @Test
    @DisplayName("ŝ is clamped to [0; 0.5]: a plan costlier than solo gives 0, very high savings give 0.5")
    void clamped() {
        recent(run(MatrixSource.GRAPHHOPPER, "1000", "1200"));
        assertThat(service.forecastFill(CARRIER)).isEqualByComparingTo("0");

        recent(run(MatrixSource.GRAPHHOPPER, "1000", "100"));
        assertThat(service.forecastFill(CARRIER)).isEqualByComparingTo("0.5");
        assertThat(service.price(CARRIER, new BigDecimal("100.00"))).isEqualByComparingTo("89.60");
    }
}
