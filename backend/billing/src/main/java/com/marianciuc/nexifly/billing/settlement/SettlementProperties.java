package com.marianciuc.nexifly.billing.settlement;

import java.math.BigDecimal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code billing.settlement.*}. {@code cashLimit}: the B2B cash payment limit of the {@code CASH_LIMIT} warning
 * (decision 10, env {@code BILLING_SETTLEMENT_CASH_LIMIT}, default the verified 15000.00); blank → {@code null} → the
 * warning is off. {@code csvMaxRows}: rows of one CSV export (default and upper bound 10 000, Global Constraints;
 * clamped to 1…10 000).
 */
@ConfigurationProperties("billing.settlement")
public record SettlementProperties(BigDecimal cashLimit, @DefaultValue("10000") int csvMaxRows) {

    public static final int CSV_MAX_ROWS = 10_000;

    public SettlementProperties {
        csvMaxRows = Math.clamp(csvMaxRows, 1, CSV_MAX_ROWS);
    }
}
