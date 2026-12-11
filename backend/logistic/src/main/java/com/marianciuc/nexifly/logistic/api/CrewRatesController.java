package com.marianciuc.nexifly.logistic.api;

import com.marianciuc.nexifly.logistic.carrier.CarrierScopeResolver;
import com.marianciuc.nexifly.logistic.common.Roles;
import com.marianciuc.nexifly.logistic.crew.CrewRatesService;
import com.marianciuc.nexifly.logistic.web.dto.OpsDtos;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * SCR-418 crew rates (frontend-api-map §11.2, `api/logistics/ops-queries.ts`): EU 561 remedy economics editable at
 * runtime by the logistics workspace (same capability as the vehicle-type tariff, {@link Roles#FLEET}).
 */
@RestController
@RequestMapping("/api/v1/logistics/planning/settings/crew-rates")
@PreAuthorize(Roles.FLEET)
public class CrewRatesController {

    private final CrewRatesService crewRates;
    private final CarrierScopeResolver resolver;

    public CrewRatesController(CrewRatesService crewRates, CarrierScopeResolver resolver) {
        this.crewRates = crewRates;
        this.resolver = resolver;
    }

    @GetMapping
    public OpsDtos.CrewRates get() {
        return toDto(crewRates.view(resolver.current()));
    }

    @PutMapping
    public OpsDtos.CrewRates save(@Valid @RequestBody OpsDtos.CrewRatesInput body) {
        return toDto(crewRates.update(resolver.current(), body.overnightAllowance(), body.secondDriverPerHour(), body.overtimeFactor()));
    }

    private static OpsDtos.CrewRates toDto(CrewRatesService.View v) {
        return new OpsDtos.CrewRates(v.rates().overnightAllowance().doubleValue(),
                v.rates().secondDriverPerHour().doubleValue(), v.rates().overtimeFactor().doubleValue(),
                v.updatedAt() == null ? null : v.updatedAt().toString());
    }
}
