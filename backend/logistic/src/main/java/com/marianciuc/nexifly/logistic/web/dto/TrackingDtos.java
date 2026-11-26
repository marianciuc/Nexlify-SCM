package com.marianciuc.nexifly.logistic.web.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/** `frontend/src/api/orders/purchase-types.ts:ShipmentTracking`. */
public final class TrackingDtos {

    private TrackingDtos() {
    }

    public record LatLng(double lat, double lng) {
    }

    public record Window(String start, String end) {
    }

    public record Delay(String newStart, String newEnd, String originalStart, String originalEnd, String reason) {
    }

    public record TrackingStop(String id, String name, String kind, String time,
                               @JsonInclude(JsonInclude.Include.ALWAYS) Integer delayMinutes, boolean done,
                               double lat, double lng) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ShipmentTracking(String shipmentNumber, String tripNumber, String vehicle, String eta, Window window,
                                   Delay delay, boolean tilesUnavailable, List<LatLng> path, LatLng vehiclePosition,
                                   List<TrackingStop> stops) {
    }

    public record GeocodeResult(double lat, double lng) {
    }
}
