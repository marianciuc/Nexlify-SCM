package com.marianciuc.nexifly.inventory.catalog;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * One packaging level of a master product (vault note 33 §3 {@code ProductPackaging}): UNIT, CARTON, PALLET.
 * {@code unitsPerLevel} = units per carton (CARTON) or cartons per pallet (PALLET); {@code grossWeightKg} is the
 * gross weight of one item of that level.
 */
@Entity
@Table(name = "product_packaging")
@Getter
@Setter
public class ProductPackaging {

    public static final String UNIT = "UNIT";
    public static final String CARTON = "CARTON";
    public static final String PALLET = "PALLET";

    @Id
    private UUID id;
    @Column(name = "master_product_id")
    private UUID masterProductId;
    private String level;
    @Column(name = "units_per_level")
    private int unitsPerLevel = 1;
    @Column(name = "dimensions_mm")
    private String dimensionsMm = "";
    @Column(name = "gross_weight_kg")
    private BigDecimal grossWeightKg = BigDecimal.ZERO;
    private boolean stackable = true;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Column(name = "updated_by")
    private String updatedBy;
}
