package com.marianciuc.nexifly.inventory.location;

/** Request/response shapes of the zone and location endpoints. */
public final class LocationDtos {

    private LocationDtos() {
    }

    public record ZoneView(String id, String warehouseId, String code, String name, String kind) {
    }

    public record ZoneInput(String code, String name, String kind) {
    }

    public record LocationView(String id, String warehouseId, String zoneId, String zoneCode, String code,
                               boolean active, boolean isDefault) {
    }

    public record LocationInput(String code, String zoneId, Boolean active) {
    }

    public record MoveInput(String locationId) {
    }

    public record Placement(String batchId, String locationId, String location) {
    }
}
