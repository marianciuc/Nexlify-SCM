package com.marianciuc.nexifly.inventory.location;

import java.util.List;

import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.location.LocationDtos.LocationInput;
import com.marianciuc.nexifly.inventory.location.LocationDtos.LocationView;
import com.marianciuc.nexifly.inventory.location.LocationDtos.MoveInput;
import com.marianciuc.nexifly.inventory.location.LocationDtos.Placement;
import com.marianciuc.nexifly.inventory.location.LocationDtos.ZoneInput;
import com.marianciuc.nexifly.inventory.location.LocationDtos.ZoneView;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Zones and locations of a warehouse; moving a batch between locations (WS-1, BIN_LOCATIONS). */
@RestController
@RequestMapping("/api/v1/inventory")
public class LocationController {

    private final LocationService service;

    public LocationController(LocationService service) {
        this.service = service;
    }

    @GetMapping("/warehouses/{id}/zones")
    @PreAuthorize(Roles.PRODUCT_READ)
    public List<ZoneView> zones(@PathVariable String id) {
        return service.zones(Caller.companyId(), Ids.uuid(id));
    }

    @PostMapping("/warehouses/{id}/zones")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Roles.PRODUCT_WRITE)
    public ZoneView createZone(@PathVariable String id, @RequestBody ZoneInput body) {
        return service.createZone(Caller.companyId(), Ids.uuid(id), body);
    }

    @PutMapping("/warehouses/{id}/zones/{zoneId}")
    @PreAuthorize(Roles.PRODUCT_WRITE)
    public ZoneView updateZone(@PathVariable String id, @PathVariable String zoneId, @RequestBody ZoneInput body) {
        return service.updateZone(Caller.companyId(), Ids.uuid(id), Ids.uuid(zoneId), body);
    }

    @GetMapping("/warehouses/{id}/locations")
    @PreAuthorize(Roles.PRODUCT_READ)
    public List<LocationView> locations(@PathVariable String id) {
        return service.locations(Caller.companyId(), Ids.uuid(id));
    }

    @PostMapping("/warehouses/{id}/locations")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Roles.PRODUCT_WRITE)
    public LocationView createLocation(@PathVariable String id, @RequestBody LocationInput body) {
        return service.createLocation(Caller.companyId(), Ids.uuid(id), body);
    }

    @PutMapping("/warehouses/{id}/locations/{locationId}")
    @PreAuthorize(Roles.PRODUCT_WRITE)
    public LocationView updateLocation(@PathVariable String id, @PathVariable String locationId,
                                       @RequestBody LocationInput body) {
        return service.updateLocation(Caller.companyId(), Ids.uuid(id), Ids.uuid(locationId), body);
    }

    @PostMapping("/batches/{batchId}/move")
    @PreAuthorize(Roles.PRODUCT_WRITE)
    public Placement move(@PathVariable String batchId, @RequestBody MoveInput body) {
        return service.move(Caller.companyId(), Ids.uuid(batchId), Ids.uuidOrNull(body == null ? null : body.locationId()));
    }
}
