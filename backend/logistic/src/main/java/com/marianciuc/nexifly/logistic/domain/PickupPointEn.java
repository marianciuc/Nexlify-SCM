package com.marianciuc.nexifly.logistic.domain;

import java.time.Instant;
import java.time.LocalTime;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Seller warehouse as a pickup point (projection of inventory `WarehouseUpserted`). */
@Entity
@Table(name = "pickup_points")
@Getter
@Setter
@NoArgsConstructor
public class PickupPointEn {
    @Id
    @Column(name = "warehouse_id")
    private UUID warehouseId;
    @Column(name = "owner_company_id", nullable = false)
    private UUID ownerCompanyId;
    @Column(nullable = false)
    private String code;
    @Column(name = "company_name", nullable = false)
    private String companyName;
    @Column(nullable = false)
    private String address;
    private double lat;
    private double lng;
    @Column(name = "window_from", nullable = false)
    private LocalTime windowFrom = LocalTime.of(7, 0);
    @Column(name = "window_to", nullable = false)
    private LocalTime windowTo = LocalTime.of(16, 0);
    @Column(name = "service_time_min")
    private int serviceTimeMin = 15;
    @Column(name = "dock_count")
    private int dockCount = 2;
    @Column(name = "auto_ready")
    private boolean autoReady;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();
}
