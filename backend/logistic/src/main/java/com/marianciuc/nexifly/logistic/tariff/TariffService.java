package com.marianciuc.nexifly.logistic.tariff;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import com.marianciuc.nexifly.logistic.domain.Enums.RunStatus;
import com.marianciuc.nexifly.logistic.domain.PlanningRunEn;
import com.marianciuc.nexifly.logistic.domain.repo.PlanningRunRepository;
import org.springframework.stereotype.Service;

/** Tariff parameters (ADR-025): m, d_share from config; ŝ = 28-day moving average of the carrier's savings. */
@Service
public class TariffService {

    private final LogisticsProperties props;
    private final PlanningRunRepository runs;
    private final Clock clock;

    public TariffService(LogisticsProperties props, PlanningRunRepository runs, Clock clock) {
        this.props = props;
        this.runs = runs;
        this.clock = clock;
    }

    public BigDecimal margin() {
        return props.tariff().margin();
    }

    public BigDecimal dShare() {
        return props.tariff().dShare();
    }

    /**
     * ŝ: average savings share of approved GraphHopper runs of the last 28 days (FALLBACK runs do not count,
     * ADR-013), clamped to [0; 0.5]; the configured default (0.25) until there is data.
     */
    public BigDecimal forecastFill(UUID carrier) {
        LocalDate today = TimeSupport.today(clock);
        List<PlanningRunEn> recent = runs.findByCarrierCompanyIdAndStatusAndDeliveryDateBetweenOrderByDeliveryDate(
                carrier, RunStatus.APPROVED, today.minusDays(28), today.plusDays(1)).stream()
                .filter(r -> r.getMatrixSource() == MatrixSource.GRAPHHOPPER && r.getSoloCost().signum() > 0)
                .toList();
        if (recent.isEmpty()) {
            return TariffCalculator.clamp(props.tariff().forecastFill());
        }
        double avg = recent.stream()
                .mapToDouble(r -> TariffCalculator.savingsShare(r.getSoloCost(), r.getPlanCost()))
                .average().orElse(props.tariff().forecastFill().doubleValue());
        return TariffCalculator.clamp(BigDecimal.valueOf(avg).setScale(4, RoundingMode.HALF_UP));
    }

    public BigDecimal price(UUID carrier, BigDecimal soloCost) {
        return TariffCalculator.price(soloCost, margin(), dShare(), forecastFill(carrier));
    }
}
