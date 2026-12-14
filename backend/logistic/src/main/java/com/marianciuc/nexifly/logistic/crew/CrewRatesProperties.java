package com.marianciuc.nexifly.logistic.crew;

import java.math.BigDecimal;

import com.marianciuc.nexifly.logistic.hos.CrewPlanner;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code nexlify.logistic.crew.*}: default crew rates (PLN net) used while the carrier has not saved its own
 * ({@code crew_rates}). Env-overridable, e.g. {@code NEXLIFY_LOGISTIC_CREW_OVERNIGHT_ALLOWANCE}.
 *
 * @param overnightAllowance  lump sum per daily rest away from the depot (diet + allowance + secured parking)
 * @param secondDriverPerHour hourly cost of the second driver (double crew)
 * @param overtimeFactor      pay factor above the target shift
 */
@ConfigurationProperties("nexlify.logistic.crew")
public record CrewRatesProperties(BigDecimal overnightAllowance, BigDecimal secondDriverPerHour,
                                  BigDecimal overtimeFactor) {

    public CrewRatesProperties {
        overnightAllowance = overnightAllowance == null ? new BigDecimal("180.00") : overnightAllowance;
        secondDriverPerHour = secondDriverPerHour == null ? new BigDecimal("45.00") : secondDriverPerHour;
        overtimeFactor = overtimeFactor == null ? new BigDecimal("1.5") : overtimeFactor;
    }

    public CrewPlanner.Rates toRates() {
        return new CrewPlanner.Rates(overnightAllowance, secondDriverPerHour, overtimeFactor);
    }
}
