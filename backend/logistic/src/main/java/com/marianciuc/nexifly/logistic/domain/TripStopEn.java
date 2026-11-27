package com.marianciuc.nexifly.logistic.domain;

import java.time.Instant;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.Enums.StopStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Route stop (vault 10 §3 `RouteStop`). Driver-side details (scans, seal, PoD, damages) are JSON columns. */
@Entity
@Table(name = "trip_stops")
@Getter
@Setter
@NoArgsConstructor
public class TripStopEn {
    @Id
    private UUID id;
    @Column(name = "trip_id", nullable = false)
    private UUID tripId;
    private int seq;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private StopKind kind;
    @Column(nullable = false)
    private String company;
    private String place;
    @Column(nullable = false)
    private String address = "";
    @Column(name = "warehouse_id")
    private UUID warehouseId;
    @Column(name = "window_from", nullable = false)
    private String windowFrom;
    @Column(name = "window_to", nullable = false)
    private String windowTo;
    @Column(nullable = false)
    private String eta;
    private int pallets;
    @Column(name = "weight_kg")
    private double weightKg;
    @Column(name = "for_date")
    private String forDate;
    private double lat;
    private double lng;
    @Column(name = "leg_km")
    private double legKm;
    @Column(name = "leg_minutes")
    private int legMinutes;

    /** 45 min driver break(s) taken on the leg to this stop (vault 38 §3). */
    @Column(name = "break_before_min")
    private int breakBeforeMin;
    /** JSON array of shipment ids served at this stop. */
    @Column(name = "shipment_ids", nullable = false)
    private String shipmentIds = "[]";
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private StopStatus status = StopStatus.PENDING;
    private String actual;
    @Column(name = "arrived_at")
    private Instant arrivedAt;
    @Column(name = "completed_at")
    private Instant completedAt;
    @Column(name = "contact_name")
    private String contactName;
    @Column(name = "contact_phone")
    private String contactPhone;
    @Column(nullable = false)
    private String scanned = "[]";
    @Column(name = "foreign_scans", nullable = false)
    private String foreignScans = "[]";
    @Column(name = "seal_number")
    private String sealNumber;
    @Column(name = "seal_photos")
    private Integer sealPhotos;
    @Column(name = "seal_recorded_at")
    private Instant sealRecordedAt;
    @Column(name = "seal_check")
    private String sealCheck;
    @Column(name = "partial_pickup")
    private String partialPickup;
    private String failure;
    @Column(nullable = false)
    private String damages = "[]";
    private String pod;

    public boolean isOpen() {
        return status == StopStatus.PENDING;
    }
}
