package com.marianciuc.nexifly.inventory.stock;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.Version;
import org.hibernate.annotations.Formula;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;

/**
 * Batch-level stock row: the unit of reservation (FEFO/FIFO), costing and traceability.
 * Available = onHand − reserved − blocked.
 */
@Entity
@Table(name = "batches")
@Getter
@Setter
public class Batch {

    @Id
    private UUID id;
    @Column(name = "seller_company_id")
    private UUID sellerCompanyId;
    @Column(name = "offer_id")
    private UUID offerId;
    @Column(name = "warehouse_id")
    private UUID warehouseId;
    @Column(name = "batch_no")
    private String batchNo;
    @Column(name = "receipt_no")
    private String receiptNo = "";
    @Column(name = "received_at")
    private Instant receivedAt;
    @Column(name = "supplier_name")
    private String supplierName = "";
    @Column(name = "expires_at")
    private LocalDate expiresAt;
    @Column(name = "location_id")
    private UUID locationId;
    /** Code of the location, read from {@code warehouse_locations}; the legacy {@code batches.location} text is dead. */
    @Formula("(SELECT l.code FROM warehouse_locations l WHERE l.id = location_id)")
    @Setter(AccessLevel.NONE)
    private String location;
    /** Code of a location assigned in this session (the formula is only read when the row is loaded). */
    @Transient
    private String placedCode;
    private int received;
    @Column(name = "on_hand")
    private int onHand;
    private int reserved;
    private int blocked;
    @Column(name = "block_reason")
    private String blockReason;
    @Column(name = "unit_cost")
    private BigDecimal unitCost = BigDecimal.ZERO;
    @Column(name = "pending_cost_delta")
    private BigDecimal pendingCostDelta;
    @Column(name = "cost_corrections")
    private int costCorrections;
    /** ACTIVE | BLOCKED | CONSUMED | RECALLED (terminal, BL-50). */
    private String status = "ACTIVE";
    /** Set by a recall (vault 34 §8): the batch never becomes available again. */
    @Column(name = "recalled_at")
    private Instant recalledAt;
    @Column(name = "recall_reason")
    private String recallReason;
    @Column(name = "recalled_by")
    private String recalledBy;
    @Version
    private long version;

    /** Places the batch into a location; {@link #getLocation()} answers its code at once. */
    public void placeAt(UUID id, String code) {
        this.locationId = id;
        this.placedCode = code;
    }

    /** Code of the batch's location ({@code ""} for a batch not yet placed). */
    public String getLocation() {
        if (placedCode != null) {
            return placedCode;
        }
        return location == null ? "" : location;
    }

    public int available() {
        return isRecalled() ? 0 : Math.max(0, onHand - reserved - blocked);
    }

    public boolean isRecalled() {
        return recalledAt != null;
    }

    /**
     * Recomputes the status after a quantity change. A recalled batch stays RECALLED and keeps every unit that is not
     * reserved blocked (a released reservation or a late receipt never becomes available stock).
     */
    public void refreshStatus() {
        if (isRecalled()) {
            blocked = Math.max(0, onHand - reserved);
            status = "RECALLED";
        } else if (onHand == 0) {
            status = "CONSUMED";
        } else if (blocked >= onHand) {
            status = "BLOCKED";
        } else {
            status = "ACTIVE";
        }
    }
}
