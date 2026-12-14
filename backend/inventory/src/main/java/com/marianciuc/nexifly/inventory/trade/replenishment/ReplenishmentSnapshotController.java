package com.marianciuc.nexifly.inventory.trade.replenishment;

import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.trade.replenishment.ReplenishmentSnapshotDtos.ReplenishmentSnapshot;

/** Called by analytics with the system identity (hence the company in the path), never by a user. */
@RestController
public class ReplenishmentSnapshotController {

    private final ReplenishmentSnapshotService service;

    public ReplenishmentSnapshotController(ReplenishmentSnapshotService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/internal/inventory/companies/{companyId}/replenishment-snapshot")
    @PreAuthorize(Roles.SYSTEM_INTERNAL)
    public ReplenishmentSnapshot snapshot(@PathVariable UUID companyId,
                                          @RequestParam(required = false) UUID productId) {
        return service.snapshot(companyId, productId);
    }
}
