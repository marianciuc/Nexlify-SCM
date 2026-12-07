package com.marianciuc.nexifly.billing.settlement;

import java.math.BigDecimal;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code billing.settlement.*}. {@code cashLimit}: the B2B cash payment limit of the {@code CASH_LIMIT} warning
 * (decision 10, env {@code BILLING_SETTLEMENT_CASH_LIMIT}, default the verified 15000.00); blank → {@code null} → the
 * warning is off.
 */
@ConfigurationProperties("billing.settlement")
public record SettlementProperties(BigDecimal cashLimit) {
}
