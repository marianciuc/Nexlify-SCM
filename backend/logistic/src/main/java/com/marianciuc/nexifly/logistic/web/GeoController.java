package com.marianciuc.nexifly.logistic.web;

import com.marianciuc.nexifly.logistic.routing.Gazetteer;
import com.marianciuc.nexifly.logistic.web.dto.TrackingDtos;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Address pin for company locations (`company/queries.ts#useGeocodeAddressMutation`): `{lat, lng}` or `null`. */
@RestController
@RequestMapping("/api/v1/geo")
public class GeoController {

    private final Gazetteer gazetteer;

    public GeoController(Gazetteer gazetteer) {
        this.gazetteer = gazetteer;
    }

    @GetMapping("/geocode")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<TrackingDtos.GeocodeResult> geocode(@RequestParam(required = false) String city,
                                                              @RequestParam(required = false) String street) {
        String text = ((street == null ? "" : street) + ", " + (city == null ? "" : city)).trim();
        return ResponseEntity.ok(gazetteer.geocode(city != null && !city.isBlank() ? city : text)
                .map(p -> new TrackingDtos.GeocodeResult(p.lat(), p.lng())).orElse(null));
    }
}
