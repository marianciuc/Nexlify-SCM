package com.marianciuc.nexifly.inventory.documents;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "stocktake_lines")
@Getter
@Setter
public class StocktakeLine {

    @Id
    private UUID id;
    @Column(name = "stocktake_id")
    private UUID stocktakeId;
    @Column(name = "line_no")
    private int lineNo;
    @Column(name = "batch_id")
    private UUID batchId;
    private String location = "";
    @Column(name = "batch_no")
    private String batchNo = "";
    @Column(name = "product_name")
    private String productName = "";
    private int expected;
    private Integer counted;
    private boolean recounted;
    @Column(name = "unit_cost")
    private BigDecimal unitCost = BigDecimal.ZERO;
    @Column(name = "counted_at")
    private Instant countedAt;

    /** Counted minus expected; 0 while not counted. */
    public int diff() {
        return counted == null ? 0 : counted - expected;
    }
}
