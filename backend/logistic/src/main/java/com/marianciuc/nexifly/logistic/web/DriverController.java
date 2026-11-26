package com.marianciuc.nexifly.logistic.web;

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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Driver app (frontend-api-map §11.3). Actions are events `{id, type, payload}` deduplicated by {@code id} (the
 * offline queue replays them in order). {@code X-User-Email} is injected by the gateway (used once to bind the
 * driver profile to the account).
 */
@RestController
@RequestMapping("/api/v1/logistics/driver")
@PreAuthorize(Roles.DRIVER)
public class DriverController {

    private static final String EMAIL = "X-User-Email";

    private final DriverService drivers;

    public DriverController(DriverService drivers) {
        this.drivers = drivers;
    }

    /** Trip of the day; JSON {@code null} when there is none (SCR-501 E1). */
    @GetMapping("/trip/today")
    public ResponseEntity<DriverDtos.DriverTrip> today(@RequestHeader(value = EMAIL, required = false) String email) {
        return ResponseEntity.ok(drivers.today(email));
    }

    @PostMapping("/trips/{tripId}/events")
    public DriverDtos.DriverEventResult event(@PathVariable String tripId, @Valid @RequestBody DriverDtos.DriverEvent body,
                                              @RequestHeader(value = EMAIL, required = false) String email) {
        return drivers.handle(email, tripId, body);
    }

    /** Offline queue flush: the trip comes from the event (or the trip of the day). */
    @PostMapping("/events")
    public DriverDtos.DriverEventResult queued(@Valid @RequestBody DriverDtos.DriverEvent body,
                                               @RequestHeader(value = EMAIL, required = false) String email) {
        return drivers.handle(email, null, body);
    }

    @PostMapping("/positions")
    public ResponseEntity<Void> position(@RequestBody DriverDtos.PositionInput body,
                                         @RequestHeader(value = EMAIL, required = false) String email) {
        drivers.position(email, body);
        return ResponseEntity.noContent().build();
    }
}
