package com.marianciuc.nexifly.logistic.crew;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.common.LogisticsErrors;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.CrewRatesEn;
import com.marianciuc.nexifly.logistic.hos.CrewPlanner;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Editable EU 561 crew rates of the carrier (SCR-418): the stored row, else the {@code nexlify.logistic.crew.*}
 * defaults. Read at every quote / planning run, so a change applies without a redeploy.
 */
@Service
public class CrewRatesService {

    /** Rates and when the carrier last changed them ({@code null}: configuration defaults in force). */
    public record View(CrewPlanner.Rates rates, Instant updatedAt) {
    }

    private final CrewRatesRepository repo;
    private final CrewRatesProperties defaults;
    private final LogisticsProperties props;
    private final Clock clock;

    public CrewRatesService(CrewRatesRepository repo, CrewRatesProperties defaults, LogisticsProperties props,
                            Clock clock) {
        this.repo = repo;
        this.defaults = defaults;
        this.props = props;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public CrewPlanner.Rates current() {
        return view().rates();
    }

    @Transactional(readOnly = true)
    public View view() {
        return repo.findById(carrier())
                .map(r -> new View(new CrewPlanner.Rates(r.getOvernightAllowance(), r.getSecondDriverPerHour(),
                        r.getOvertimeFactor()), r.getUpdatedAt()))
                .orElseGet(() -> new View(defaults.toRates(), null));
    }

    @Transactional
    public View update(BigDecimal overnightAllowance, BigDecimal secondDriverPerHour, BigDecimal overtimeFactor) {
        CrewPlanner.Rates rates;
        try {
            rates = new CrewPlanner.Rates(overnightAllowance, secondDriverPerHour, overtimeFactor);
        } catch (IllegalArgumentException e) {
            throw LogisticsErrors.unprocessable("CREW_RATES_INVALID", e.getMessage());
        }
        CrewRatesEn row = repo.findById(carrier()).orElseGet(() -> {
            CrewRatesEn n = new CrewRatesEn();
            n.setCarrierCompanyId(carrier());
            return n;
        });
        row.setOvernightAllowance(rates.overnightAllowance().setScale(2, RoundingMode.HALF_UP));
        row.setSecondDriverPerHour(rates.secondDriverPerHour().setScale(2, RoundingMode.HALF_UP));
        row.setOvertimeFactor(rates.overtimeFactor().setScale(3, RoundingMode.HALF_UP));
        row.setUpdatedAt(clock.instant());
        repo.save(row);
        return new View(new CrewPlanner.Rates(row.getOvernightAllowance(), row.getSecondDriverPerHour(),
                row.getOvertimeFactor()), row.getUpdatedAt());
    }

    private UUID carrier() {
        return props.platformCarrierId();
    }
}
