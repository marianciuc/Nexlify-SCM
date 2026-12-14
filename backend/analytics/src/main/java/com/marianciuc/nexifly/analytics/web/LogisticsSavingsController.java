package com.marianciuc.nexifly.analytics.web;

import com.marianciuc.nexifly.analytics.logistics.LogisticsSavingsService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Consolidation savings of the platform fleet (note 13 §5): platform aggregate — dispatch (LOGISTICS_OPERATOR /
 * LOGISTICS_PLANNER), the moderator and the platform admin; company roles get 403.
 */
@RestController
@RequestMapping("/api/v1/analytics/logistics")
public class LogisticsSavingsController {

    static final String SAVINGS_ROLES =
            "hasAnyRole('LOGISTICS_OPERATOR','LOGISTICS_PLANNER','PLATFORM_MODERATOR','PLATFORM_ADMIN')";

    private final LogisticsSavingsService savings;

    public LogisticsSavingsController(LogisticsSavingsService savings) {
        this.savings = savings;
    }

    /** {@code from}/{@code to}: inclusive ISO dates (default: current month to date); {@code depotId}: depot code. */
    @GetMapping("/savings")
    @PreAuthorize(SAVINGS_ROLES)
    public LogisticsSavingsService.SavingsReport savings(@RequestParam(required = false) String from,
                                                         @RequestParam(required = false) String to,
                                                         @RequestParam(required = false) String depotId) {
        return savings.savings(from, to, depotId);
    }
}
