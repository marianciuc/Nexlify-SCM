package com.marianciuc.nexifly.analytics.forecast.service;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

import com.marianciuc.nexifly.analytics.forecast.domain.ServiceLevel;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SettingsView;

/** The company settings a run uses; stored with the run ({@code forecast_runs.settings}). */
public record SettingsSnapshot(ServiceLevel level, int reviewWeeks, int overstockWeeks, int deadStockDays,
                               int defaultLeadTimeDays, long version) {

    /** Spec §5.12 defaults: 95 %, R = 2, overstock 12 weeks, dead stock 90 days, lead time 14 days. */
    public static final SettingsSnapshot DEFAULTS = new SettingsSnapshot(ServiceLevel.P95, 2, 12, 90, 14, 0);

    public static SettingsSnapshot of(SettingsView v) {
        return new SettingsSnapshot(ServiceLevel.of(new BigDecimal(v.serviceLevel())).orElseThrow(),
                v.reviewWeeks(), v.overstockWeeks(), v.deadStockDays(), v.defaultLeadTimeDays(), v.version());
    }

    /** {@code serviceLevel} as text with 3 decimals, as on the API. */
    public static String levelText(ServiceLevel level) {
        return BigDecimal.valueOf(level.level()).setScale(3).toPlainString();
    }

    /** JSON layout of {@code forecast_runs.settings}. */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("serviceLevel", levelText(level));
        m.put("reviewWeeks", reviewWeeks);
        m.put("overstockWeeks", overstockWeeks);
        m.put("deadStockDays", deadStockDays);
        m.put("defaultLeadTimeDays", defaultLeadTimeDays);
        m.put("version", version);
        return m;
    }
}
