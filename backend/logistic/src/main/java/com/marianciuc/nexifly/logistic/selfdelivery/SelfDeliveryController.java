package com.marianciuc.nexifly.logistic.selfdelivery;

import com.marianciuc.nexifly.logistic.carrier.CarrierErrors;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.carrier.CarrierScopeResolver;
import com.marianciuc.nexifly.logistic.common.Roles;
import com.marianciuc.nexifly.logistic.selfdelivery.SelfDeliveryDtos.SelfDeliveryInput;
import com.marianciuc.nexifly.logistic.selfdelivery.SelfDeliveryDtos.SelfDeliveryView;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Seller's "Dostawa własna" settings (WS-6 §5.12): partner fleets only, the platform carrier gets 403. */
@RestController
@RequestMapping("/api/v1/logistics/self-delivery")
@PreAuthorize(Roles.FLEET)
public class SelfDeliveryController {

    private final CarrierScopeResolver resolver;
    private final SelfDeliveryService service;

    public SelfDeliveryController(CarrierScopeResolver resolver, SelfDeliveryService service) {
        this.resolver = resolver;
        this.service = service;
    }

    @GetMapping
    public SelfDeliveryView selfDelivery() {
        return service.view(partner());
    }

    @PutMapping
    public SelfDeliveryView saveSelfDelivery(@Valid @RequestBody SelfDeliveryInput body) {
        return service.update(partner(), body);
    }

    private CarrierScope partner() {
        CarrierScope scope = resolver.current();
        if (scope.isPlatform()) {
            throw CarrierErrors.fleetAccessDenied("Self delivery is a setting of a partner fleet");
        }
        return scope;
    }
}
