package com.marianciuc.nexifly.analytics.forecast.web;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.analytics.forecast.service.ReplenishmentCsv;
import com.marianciuc.nexifly.analytics.forecast.service.ReplenishmentViews;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ReplenishmentDetail;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ReplenishmentList;
import com.marianciuc.nexifly.analytics.plan.AnalyticsEntitlements;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.time.NexlifyTime;

/**
 * Replenishment read API (spec §7.1). Not transactional; every method checks the FORECAST plan feature of the caller's
 * company first, and the company always comes from the token.
 */
@RestController
@RequestMapping("/api/v1/analytics")
public class ReplenishmentController {

    private final ReplenishmentViews views;
    private final AnalyticsEntitlements entitlements;
    private final Clock clock;

    public ReplenishmentController(ReplenishmentViews views, AnalyticsEntitlements entitlements, Clock clock) {
        this.views = views;
        this.entitlements = entitlements;
        this.clock = clock;
    }

    @GetMapping("/replenishment")
    @PreAuthorize(ForecastRoles.READ)
    public ReplenishmentList list(@RequestParam(required = false) String status,
                                  @RequestParam(required = false) String q,
                                  @RequestParam(required = false) UUID supplierId,
                                  @RequestParam(required = false) String sort) {
        UUID company = TenantContext.requireCompanyId();
        entitlements.requireForecast(company);
        return CostMask.of(views.list(company, status, q, supplierId, sort));
    }

    @GetMapping("/replenishment.csv")
    @PreAuthorize(ForecastRoles.READ)
    public ResponseEntity<byte[]> csv(@RequestParam(required = false) String status,
                                      @RequestParam(required = false) String q,
                                      @RequestParam(required = false) UUID supplierId,
                                      @RequestParam(required = false) String sort) {
        UUID company = TenantContext.requireCompanyId();
        entitlements.requireForecast(company);
        ReplenishmentList list = CostMask.of(views.list(company, status, q, supplierId, sort));
        String file = "dozamawianie_" + LocalDate.now(clock.withZone(NexlifyTime.ZONE)) + ".csv";
        ResponseEntity.BodyBuilder response = ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file).build()
                        .toString());
        if (ReplenishmentCsv.truncated(list)) {
            response.header("X-Export-Truncated", "true");
        }
        return response.body(ReplenishmentCsv.write(list));
    }

    @GetMapping("/replenishment/{productId}")
    @PreAuthorize(ForecastRoles.READ)
    public ReplenishmentDetail detail(@PathVariable UUID productId) {
        UUID company = TenantContext.requireCompanyId();
        entitlements.requireForecast(company);
        return CostMask.of(views.detail(company, productId));
    }
}
