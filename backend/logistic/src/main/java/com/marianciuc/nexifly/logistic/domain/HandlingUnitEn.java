package com.marianciuc.nexifly.logistic.domain;

import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.Enums.HuKind;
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
@Table(name = "shipment_handling_units")
@Getter
@Setter
@NoArgsConstructor
public class HandlingUnitEn {
    @Id
    private UUID id;
    @Column(name = "shipment_id", nullable = false)
    private UUID shipmentId;
    private int seq;
    @Column(nullable = false)
    private String sscc;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private HuKind kind;
    @Column(name = "length_mm")
    private int lengthMm;
    @Column(name = "width_mm")
    private int widthMm;
    @Column(name = "height_mm")
    private int heightMm;
    @Column(name = "weight_kg")
    private double weightKg;
    private boolean stackable;
    private boolean locked;

    public String kindLabel() {
        return switch (kind) {
            case EUR -> "EUR 1200×800";
            case IND -> "IND 1200×1000";
            case PARCELS -> "Paczki";
        };
    }
}
