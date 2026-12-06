package com.marianciuc.nexifly.inventory.mixup;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** "Shortage of X + surplus of the similar Y": a suggestion that a user accepts or dismisses; it never posts stock. */
@Entity
@Table(name = "mixup_hints")
@Getter
@Setter
public class MixupHint {

    public static final String NEW = "NEW";
    public static final String ACCEPTED = "ACCEPTED";
    public static final String DISMISSED = "DISMISSED";
    public static final String STOCKTAKE = "STOCKTAKE";

    @Id
    private UUID id;
    @Column(name = "company_id")
    private UUID companyId;
    @Column(name = "warehouse_id")
    private UUID warehouseId;
    private String source;
    @Column(name = "stocktake_id")
    private UUID stocktakeId;
    @Column(name = "shortage_product_id")
    private UUID shortageProductId;
    @Column(name = "surplus_product_id")
    private UUID surplusProductId;
    @Column(name = "shortage_qty")
    private int shortageQty;
    @Column(name = "surplus_qty")
    private int surplusQty;
    private BigDecimal score = BigDecimal.ZERO;
    @Column(name = "value_diff")
    private BigDecimal valueDiff = BigDecimal.ZERO;
    private String status = NEW;
    @Column(name = "decided_by")
    private String decidedBy;
    @Column(name = "decided_at")
    private Instant decidedAt;
    @Column(name = "created_at")
    private Instant createdAt;
}
