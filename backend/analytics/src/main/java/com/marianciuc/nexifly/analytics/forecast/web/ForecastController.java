package com.marianciuc.nexifly.analytics.forecast.web;

import java.util.List;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.analytics.forecast.service.Actor;
import com.marianciuc.nexifly.analytics.forecast.service.ForecastRunService;
import com.marianciuc.nexifly.analytics.forecast.service.ForecastSettingsService;
import com.marianciuc.nexifly.analytics.forecast.service.ReplenishmentViews;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.AuditView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSettingsInput;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSettingsSaved;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.RunView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SettingsInput;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SettingsSaved;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SettingsView;
import com.marianciuc.nexifly.analytics.plan.AnalyticsEntitlements;
import com.marianciuc.nexifly.commons.context.TenantContext;

/**
 * Forecast runs, settings and audit (spec §7.1, §7.2). Not transactional: a run makes an HTTP call and manages its own
 * transactions. Every method checks the FORECAST plan feature of the caller's company first; the company always comes
 * from the token.
 */
@RestController
@RequestMapping("/api/v1/analytics/forecast")
public class ForecastController {

    private final ForecastRunService runs;
    private final ForecastSettingsService settings;
    private final ReplenishmentViews views;
    private final AnalyticsEntitlements entitlements;

    public ForecastController(ForecastRunService runs, ForecastSettingsService settings, ReplenishmentViews views,
                              AnalyticsEntitlements entitlements) {
        this.runs = runs;
        this.settings = settings;
        this.views = views;
        this.entitlements = entitlements;
    }

    private UUID company() {
        UUID company = TenantContext.requireCompanyId();
        entitlements.requireForecast(company);
        return company;
    }

    @GetMapping("/runs")
    @PreAuthorize(ForecastRoles.READ)
    public List<RunView> runs(@RequestParam(defaultValue = "20") int limit) {
        return views.runs(company(), limit);
    }

    @GetMapping("/settings")
    @PreAuthorize(ForecastRoles.READ)
    public SettingsView settings() {
        return settings.get(company());
    }

    @GetMapping("/audit")
    @PreAuthorize(ForecastRoles.READ)
    public List<AuditView> audit(@RequestParam(required = false) UUID productId,
                                 @RequestParam(defaultValue = "50") int limit) {
        return views.audit(company(), productId, limit);
    }

    @PostMapping("/runs")
    @PreAuthorize(ForecastRoles.MANAGE)
    public RunView run() {
        return runs.runManual(company(), Actor.current());
    }

    @PutMapping("/settings")
    @PreAuthorize(ForecastRoles.MANAGE)
    public SettingsSaved saveSettings(@RequestBody SettingsInput in) {
        return runs.saveSettingsAndRun(company(), in, Actor.current());
    }

    @PutMapping("/products/{productId}/settings")
    @PreAuthorize(ForecastRoles.MANAGE)
    public ProductSettingsSaved saveProductSettings(@PathVariable UUID productId,
                                                    @RequestBody ProductSettingsInput in) {
        return CostMask.of(runs.saveProductSettingsAndRun(company(), productId, in, Actor.current()));
    }
}
