package com.marianciuc.nexifly.analytics.forecast.web;

/**
 * API records of the forecast (spec §7; plan decision 11: plain public records, the frontend honesty test parses them).
 * Quantities are numbers, money strings, instants ISO-8601 strings, dates {@code yyyy-MM-dd}.
 */
public final class ForecastDtos {

    private ForecastDtos() {
    }

    /** One forecast run; {@code finishedAt}/{@code error} null while RUNNING, {@code error} only on FAILED. */
    public record RunView(String id, String trigger, String status, String startedAt, String finishedAt,
                          String asOfWeek, int products, String requestedByEmail, String error) {
    }

    /** Company settings (spec §5.12); {@code serviceLevel} as text with 3 decimals ("0.950"); version 0 = defaults. */
    public record SettingsView(String serviceLevel, int reviewWeeks, int overstockWeeks, int deadStockDays,
                               int defaultLeadTimeDays, long version, String updatedAt, String updatedByEmail) {
    }

    public record SettingsInput(String serviceLevel, Integer reviewWeeks, Integer overstockWeeks,
                                Integer deadStockDays, Integer defaultLeadTimeDays, Long version) {
    }

    /** Settings saved; {@code run} null and {@code runDeferred} true when the 10-minute limit blocked the run. */
    public record SettingsSaved(SettingsView settings, RunView run, boolean runDeferred, String nextAllowedAt) {
    }

    /** {@code leadTimeDays} null clears the override; {@code excluded} null = false. */
    public record ProductSettingsInput(Integer leadTimeDays, Boolean excluded, String note, Long version) {
    }

    public record ProductSettingsView(String productId, Integer leadTimeDays, boolean excluded, String note,
                                      long version, String updatedAt, String updatedByEmail) {
    }

    /** Product settings saved and the PRODUCT run that recalculated the product. */
    public record ProductSettingsSaved(ProductSettingsView settings, RunView run) {
    }
}
