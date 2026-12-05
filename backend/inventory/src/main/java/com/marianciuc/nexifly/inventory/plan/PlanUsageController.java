package com.marianciuc.nexifly.inventory.plan;

import java.util.UUID;

import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.plan.PlanUsageService.InternalPlanUsage;
import com.marianciuc.nexifly.inventory.plan.PlanUsageService.CompanyUsage;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Plan usage of the caller's company (settings → plan) and, for users' downgrade guard, of any company. */
@RestController
public class PlanUsageController {

    private final PlanUsageService service;

    public PlanUsageController(PlanUsageService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/inventory/plan-usage")
    @PreAuthorize(Roles.WAREHOUSE_READ)
    public CompanyUsage usage() {
        return service.usage(Caller.companyId());
    }

    /** Called by users (system identity) before a plan downgrade: {@code {warehouses}}. */
    @GetMapping("/api/v1/internal/inventory/plan-usage/{companyId}")
    @PreAuthorize(Roles.SYSTEM_INTERNAL)
    public InternalPlanUsage internalUsage(@PathVariable UUID companyId) {
        return service.internalUsage(companyId);
    }
}
