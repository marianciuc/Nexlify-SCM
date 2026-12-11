package com.marianciuc.nexifly.logistic.carrier;

import java.util.List;

import com.marianciuc.nexifly.logistic.common.Roles;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /api/v1/logistics/audit} (WS-6 §5.16, §7.1): the change history of the caller's own fleet. */
@RestController
@RequestMapping("/api/v1/logistics/audit")
public class FleetAuditController {

    private final CarrierScopeResolver resolver;
    private final FleetAudit audit;

    public FleetAuditController(CarrierScopeResolver resolver, FleetAudit audit) {
        this.resolver = resolver;
        this.audit = audit;
    }

    @GetMapping
    @PreAuthorize(Roles.FLEET)
    public List<FleetAuditView> list(@RequestParam(required = false) String entityType,
                                     @RequestParam(required = false) String entityId,
                                     @RequestParam(required = false) String actor,
                                     @RequestParam(required = false) String from,
                                     @RequestParam(required = false) String to,
                                     @RequestParam(required = false) String limit) {
        return audit.list(resolver.current(), entityType, entityId, actor, from, to, limit);
    }
}
