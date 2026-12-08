package com.marianciuc.nexifly.logistic.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.Enums.VehicleStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "vehicles")
@Getter
@Setter
@NoArgsConstructor
public class VehicleEn {
    @Id
    private UUID id;
    @Column(nullable = false)
    private String slug;
    @Column(name = "carrier_company_id", nullable = false)
    private UUID carrierCompanyId;
    @Column(nullable = false)
    private String plate;
    @Column(name = "type_code", nullable = false)
    private String typeCode;
    @Column(nullable = false)
    private String description;
    @Column(name = "depot_code", nullable = false)
    private String depotCode;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private VehicleStatus status = VehicleStatus.AVAILABLE;
    @Column(name = "service_until")
    private LocalDate serviceUntil;
    @Column(name = "odometer_km")
    private int odometerKm;
    @Column(name = "last_lat")
    private Double lastLat;
    @Column(name = "last_lng")
    private Double lastLng;
    @Column(name = "last_speed_kmh")
    private Double lastSpeedKmh;
    @Column(name = "last_signal_at")
    private Instant lastSignalAt;
    @Column(name = "retired_at")
    private Instant retiredAt;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    /** `ZS 4521K` → `zs-4521k` (frontend `plateId`). */
    public static String slugOf(String plate) {
        return plate.trim().toLowerCase().replaceAll("\\s+", "-");
    }
}
