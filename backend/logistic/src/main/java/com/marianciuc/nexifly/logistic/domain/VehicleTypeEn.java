package com.marianciuc.nexifly.logistic.domain;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Vehicle type catalogue (vault 21 §4.4). {@code planClass} is the planner's VAN/TRUCK/SEMI class. */
@Entity
@Table(name = "vehicle_types")
@Getter
@Setter
@NoArgsConstructor
public class VehicleTypeEn {
    @Id
    private String code;
    @Column(nullable = false)
    private String label;
    @Column(name = "plan_class", nullable = false)
    private String planClass;
    @Column(name = "payload_kg")
    private int payloadKg;
    private int pallets;
    private double ldm;
    @Column(name = "length_mm")
    private int lengthMm;
    @Column(name = "width_mm")
    private int widthMm;
    @Column(name = "height_mm")
    private int heightMm;
    @Column(name = "volume_m3")
    private double volumeM3;
    @Column(nullable = false)
    private String profile;
    @Column(name = "fixed_cost", nullable = false)
    private BigDecimal fixedCost;
    @Column(name = "rate_per_km", nullable = false)
    private BigDecimal ratePerKm;
    @Column(name = "rate_per_hour", nullable = false)
    private BigDecimal ratePerHour;
    @Column(name = "co2_per_km")
    private double co2PerKm;
    @Column(name = "seal_required")
    private boolean sealRequired;
    private boolean optional;
    @Column(name = "sort_order")
    private int sortOrder;
}
