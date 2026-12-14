package com.marianciuc.nexifly.billing.financing;

import java.math.BigDecimal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code billing.financing.*} of the SIMULATED financing partner (no real partner exists).
 *
 * @param feePct14   partner fee (% of the financed amount, paid by the seller) for 14 days
 * @param feePct30   partner fee for 30 days
 * @param limitA     credit limit (PLN) of a tier-A buyer; B, C and D likewise (D = no financing)
 * @param testHooks  enables {@code POST /api/v1/billing/financing/jobs/overdue?asOf=} (local profile only)
 */
@ConfigurationProperties("billing.financing")
public record FinancingProperties(
        @DefaultValue("1.50") BigDecimal feePct14,
        @DefaultValue("2.50") BigDecimal feePct30,
        @DefaultValue("100000.00") BigDecimal limitA,
        @DefaultValue("50000.00") BigDecimal limitB,
        @DefaultValue("20000.00") BigDecimal limitC,
        @DefaultValue("0.00") BigDecimal limitD,
        @DefaultValue("false") boolean testHooks) {

    BigDecimal feePct(int termDays) {
        return termDays == 14 ? feePct14 : feePct30;
    }

    BigDecimal limit(String tier) {
        return switch (tier == null ? "D" : tier) {
            case "A" -> limitA;
            case "B" -> limitB;
            case "C" -> limitC;
            default -> limitD;
        };
    }
}
