package com.marianciuc.nexifly.logistic.carrier;

import com.marianciuc.nexifly.logistic.common.Roles;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /api/v1/logistics/scope} (WS-6 §7.1): the caller's carrier kind, module state and fleet size. */
@RestController
@RequestMapping("/api/v1/logistics/scope")
public class ScopeController {

    private final CarrierScopeResolver resolver;
    private final ScopeService scopes;

    public ScopeController(CarrierScopeResolver resolver, ScopeService scopes) {
        this.resolver = resolver;
        this.scopes = scopes;
    }

    @GetMapping
    @PreAuthorize(Roles.FLEET + " or " + Roles.SCOPE_DRIVER)
    public ScopeView get() {
        return scopes.view(resolver.forCaller());
    }
}
