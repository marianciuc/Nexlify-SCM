package com.marianciuc.nexifly.users.admin;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Read-only project parameters (SCR-732, {@code platform/admin-ops-types.ts:PlatformSettings}); changing them is a
 * config release (ADR-021). Defaults = vault 29/35/36/40 parameters. Money as decimal strings.
 */
@ConfigurationProperties("nexlify.platform-settings")
public record PlatformSettings(@DefaultValue Tariff tariff, @DefaultValue Risk risk,
                               @DefaultValue Commissions commissions, @DefaultValue Operations operations) {

    public record Tariff(@DefaultValue("12") double marginPct, @DefaultValue("0.5") double dShare,
                         @DefaultValue("0.72") double expectedFill, @DefaultValue("4.20") String baseRatePerKm,
                         @DefaultValue("85.00") String baseRatePerHour) {
    }

    public record Risk(@DefaultValue("3") double r3AmountMultiplier, @DefaultValue("2") int r6OverdueInvoices,
                       @DefaultValue("7") int r6OverdueDays, @DefaultValue("7") int r7IbanChangeDays,
                       @DefaultValue("4") int reviewSlaHours, @DefaultValue("24") int autoCancelHours) {
    }

    public record Commissions(@DefaultValue("5") double defaultRatePct, @DefaultValue("3.5") double minRatePct,
                              @DefaultValue("6") double maxRatePct, @DefaultValue("1") int invoicingDay) {
    }

    public record Operations(@DefaultValue("14:00") String orderCutoff, @DefaultValue("15:00") String vrpRun,
                             @DefaultValue("12") int kybReverifyMonths) {
    }
}
