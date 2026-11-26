package com.marianciuc.nexifly.inventory.documents;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

/** Stocktake sheet (INW, vault 34 §7.3): OPEN → COUNTING ⇄ COUNTED → POSTED; OPEN/COUNTING → CANCELLED. */
@Entity
@Table(name = "stocktakes")
@Getter
@Setter
public class Stocktake {

    @Id
    private UUID id;
    @Column(name = "owner_company_id")
    private UUID ownerCompanyId;
    @Column(name = "warehouse_id")
    private UUID warehouseId;
    private String number;
    @Column(name = "zone_id")
    private String zoneId;
    private boolean blind = true;
    @Column(name = "counter_name")
    private String counterName = "";
    private String status = "OPEN";
    private int positions;
    @Column(name = "started_at")
    private Instant startedAt;
    @Column(name = "started_by")
    private String startedBy;
    @Column(name = "posted_at")
    private Instant postedAt;
    @Column(name = "posted_by")
    private String postedBy;
    @Column(name = "posted_differences")
    private Integer postedDifferences;
    @Column(name = "posted_value")
    private BigDecimal postedValue;
    @Column(name = "document_id")
    private UUID documentId;
    @Version
    private Long version;
}
