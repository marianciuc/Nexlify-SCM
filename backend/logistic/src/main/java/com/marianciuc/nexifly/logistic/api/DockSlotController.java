package com.marianciuc.nexifly.logistic.api;

import java.util.stream.Stream;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.logistic.carrier.CarrierScopeResolver;
import com.marianciuc.nexifly.logistic.ops.DockService;
import com.marianciuc.nexifly.logistic.web.dto.DockDtos;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Seller loading day (frontend-api-map §3.4 rows `/dock-slots/*`; dock slots are produced by logistic). Warehouse staff
 * works on the slots of its own warehouses, whoever the seller is; logistics staff must belong to the platform carrier.
 */
@RestController
@RequestMapping("/api/v1/dock-slots")
@PreAuthorize("hasAnyRole('WAREHOUSE_OPERATOR','WAREHOUSE_SUPERVISOR','COMPANY_ADMIN','SALES_MANAGER',"
        + "'LOGISTICS_OPERATOR','LOGISTICS_PLANNER','HUB_OPERATOR','PLATFORM_ADMIN')")
public class DockSlotController {

    private final DockService docks;
    private final CarrierScopeResolver resolver;

    public DockSlotController(DockService docks, CarrierScopeResolver resolver) {
        this.docks = docks;
        this.resolver = resolver;
    }

    private DockService docks() {
        if (Stream.of("LOGISTICS_OPERATOR", "LOGISTICS_PLANNER", "HUB_OPERATOR", "PLATFORM_ADMIN")
                .anyMatch(TenantContext.require()::hasRole)) {
            resolver.current().requirePlatform();
        }
        return docks;
    }

    @GetMapping("/today")
    public DockDtos.LoadingDay today() {
        return docks().today();
    }

    @PostMapping("/confirm")
    public DockDtos.LoadingDay confirm(@RequestBody DockDtos.ConfirmInput body) {
        return docks().confirm(body.ids());
    }

    @PostMapping("/{slotId}/change-request")
    public DockDtos.LoadingDay changeRequest(@PathVariable String slotId, @RequestBody DockDtos.ChangeRequestInput body) {
        return docks().changeRequest(slotId, body);
    }

    @PostMapping("/{slotId}/start")
    public DockDtos.LoadingDay start(@PathVariable String slotId) {
        return docks().start(slotId);
    }

    @PostMapping("/{slotId}/scans")
    public DockDtos.LoadingDay scan(@PathVariable String slotId, @RequestBody DockDtos.ScanInput body) {
        return docks().scan(slotId, body.code());
    }

    @PostMapping("/{slotId}/complete")
    public DockDtos.LoadingDay complete(@PathVariable String slotId, @RequestBody DockDtos.CompleteLoadingInput body) {
        return docks().complete(slotId, body);
    }
}
