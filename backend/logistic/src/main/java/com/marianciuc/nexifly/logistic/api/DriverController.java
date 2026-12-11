package com.marianciuc.nexifly.logistic.api;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.logistic.carrier.CarrierScopeResolver;
import com.marianciuc.nexifly.logistic.common.Roles;
import com.marianciuc.nexifly.logistic.trip.DriverService;
import com.marianciuc.nexifly.logistic.web.dto.DriverDtos;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Driver app (frontend-api-map §11.3). Actions are events `{id, type, payload}` deduplicated by {@code id} (the
 * offline queue replays them in order). The e-mail comes from the verified JWT ({@code email} claim, ADR-005)
 * and is used once to bind the driver profile to the account.
 */
@RestController
@RequestMapping("/api/v1/logistics/driver")
@PreAuthorize(Roles.DRIVER)
public class DriverController {

    private final DriverService drivers;
    private final CarrierScopeResolver resolver;

    public DriverController(DriverService drivers, CarrierScopeResolver resolver) {
        this.drivers = drivers;
        this.resolver = resolver;
    }

    /** Trip of the day; JSON {@code null} when there is none (SCR-501 E1). */
    @GetMapping("/trip/today")
    public ResponseEntity<DriverDtos.DriverTrip> today() {
        return ResponseEntity.ok(drivers.today(resolver.forDriver(), email()));
    }

    @PostMapping("/trips/{tripId}/events")
    public DriverDtos.DriverEventResult event(@PathVariable String tripId, @Valid @RequestBody DriverDtos.DriverEvent body) {
        return drivers.handle(resolver.forDriver(), email(), tripId, body);
    }

    /** Offline queue flush: the trip comes from the event (or the trip of the day). */
    @PostMapping("/events")
    public DriverDtos.DriverEventResult queued(@Valid @RequestBody DriverDtos.DriverEvent body) {
        return drivers.handle(resolver.forDriver(), email(), null, body);
    }

    @PostMapping("/positions")
    public ResponseEntity<Void> position(@RequestBody DriverDtos.PositionInput body) {
        drivers.position(resolver.forDriver(), email(), body);
        return ResponseEntity.noContent().build();
    }

    private static String email() {
        return TenantContext.current().map(CurrentUser::email).orElse(null);
    }
}
