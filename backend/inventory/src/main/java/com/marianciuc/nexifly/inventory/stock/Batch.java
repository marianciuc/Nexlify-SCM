package com.marianciuc.nexifly.inventory.stock;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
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
    private String location = "";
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
    /** ACTIVE | BLOCKED | CONSUMED. */
    private String status = "ACTIVE";
    @Version
    private long version;

    public int available() {
        return Math.max(0, onHand - reserved - blocked);
    }

    /** Recomputes the status after a quantity change. */
    public void refreshStatus() {
        if (onHand == 0) {
            status = "CONSUMED";
        } else if (blocked >= onHand) {
            status = "BLOCKED";
        } else {
            status = "ACTIVE";
        }
    }
}
