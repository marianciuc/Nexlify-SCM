package com.marianciuc.nexifly.inventory.moderation;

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

/** Duplicate candidate pair (SCR-703/704): A = master card (wzorzec), B = merged into A. Status PENDING | DIFFERENT | MERGED. */
@Entity
@Table(name = "duplicate_pairs")
@Getter
@Setter
public class DuplicatePair {

    @Id
    private UUID id;
    @Column(name = "product_a_id")
    private UUID productAId;
    @Column(name = "product_b_id")
    private UUID productBId;
    private BigDecimal score;
    private String status = "PENDING";
    @Column(name = "category_id")
    private String categoryId;
    @Column(name = "detected_at")
    private Instant detectedAt;
    @Column(name = "decided_at")
    private Instant decidedAt;
    @Column(name = "decided_by")
    private String decidedBy;
    @Version
    private long version;
}
