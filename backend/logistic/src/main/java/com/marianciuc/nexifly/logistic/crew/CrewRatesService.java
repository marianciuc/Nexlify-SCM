package com.marianciuc.nexifly.logistic.crew;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.carrier.FleetAudit;
import com.marianciuc.nexifly.logistic.common.LogisticsErrors;
import com.marianciuc.nexifly.logistic.domain.CrewRatesEn;
import com.marianciuc.nexifly.logistic.hos.CrewPlanner;
import org.springframework.beans.factory.annotation.Autowired;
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
    private final Clock clock;

    public CrewRatesService(CrewRatesRepository repo, CrewRatesProperties defaults, Clock clock) {
        this.repo = repo;
        this.defaults = defaults;
        this.clock = clock;
    }

    private FleetAudit audit;

    /** Setter-injected: the constructor signature is recorded in the T-ARCH-01 freeze store. */
    @Autowired
    void setAudit(FleetAudit audit) {
        this.audit = audit;
    }

    private static Map<String, Object> fields(CrewPlanner.Rates r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("overnightAllowance", r.overnightAllowance());
        m.put("secondDriverPerHour", r.secondDriverPerHour());
        m.put("overtimeFactor", r.overtimeFactor());
        return m;
    }

    @Transactional(readOnly = true)
    public CrewPlanner.Rates current(UUID carrierId) {
        return read(carrierId).rates();
    }

    @Transactional(readOnly = true)
    public View view(CarrierScope scope) {
        return read(scope.carrierId());
    }

    private View read(UUID carrierId) {
        return repo.findById(carrierId)
                .map(r -> new View(new CrewPlanner.Rates(r.getOvernightAllowance(), r.getSecondDriverPerHour(),
                        r.getOvertimeFactor()), r.getUpdatedAt()))
                .orElseGet(() -> new View(defaults.toRates(), null));
    }

    @Transactional
    public View update(CarrierScope scope, BigDecimal overnightAllowance, BigDecimal secondDriverPerHour, BigDecimal overtimeFactor) {
        CrewPlanner.Rates rates;
        try {
            rates = new CrewPlanner.Rates(overnightAllowance, secondDriverPerHour, overtimeFactor);
        } catch (IllegalArgumentException e) {
            throw LogisticsErrors.unprocessable("CREW_RATES_INVALID", e.getMessage());
        }
        CrewPlanner.Rates was = read(scope.carrierId()).rates();
        CrewRatesEn row = repo.findById(scope.carrierId()).orElseGet(() -> {
            CrewRatesEn n = new CrewRatesEn();
            n.setCarrierCompanyId(scope.carrierId());
            return n;
        });
        row.setOvernightAllowance(rates.overnightAllowance().setScale(2, RoundingMode.HALF_UP));
        row.setSecondDriverPerHour(rates.secondDriverPerHour().setScale(2, RoundingMode.HALF_UP));
        row.setOvertimeFactor(rates.overtimeFactor().setScale(3, RoundingMode.HALF_UP));
        row.setUpdatedAt(clock.instant());
        repo.save(row);
        CrewPlanner.Rates saved = new CrewPlanner.Rates(row.getOvernightAllowance(), row.getSecondDriverPerHour(),
                row.getOvertimeFactor());
        audit.recordChanges(scope, "CREW_RATES_UPDATED", "CREW_RATES", "crew-rates", "Crew rates", fields(was),
                fields(saved));
        return new View(saved, row.getUpdatedAt());
    }
}
