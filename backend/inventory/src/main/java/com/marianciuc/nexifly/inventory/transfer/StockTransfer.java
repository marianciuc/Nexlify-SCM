package com.marianciuc.nexifly.inventory.transfer;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

/** Inter-warehouse transfer (MM) of one offer between two warehouses of the same seller (vault 39 §4.6). */
@Entity
@Table(name = "stock_transfers")
@Getter
@Setter
public class StockTransfer {

    /** Transfer machine, 9 states (frontend {@code StatusCode<'transfer'>}). */
    public enum Status {
        PROPOSED, PLANNED, SCHEDULED, IN_TRANSIT, RECEIVED, RECEIVED_WITH_DISCREPANCY, DISMISSED, FAILED, CANCELLED;

        /** Stock still sits (reserved) at the source. */
        public boolean beforeDispatch() {
            return this == PROPOSED || this == PLANNED || this == SCHEDULED;
        }
    }

    /** SCR-314.03: cancel allowed until the goods are issued. */
    public static final List<Status> CANCELLABLE = List.of(Status.PROPOSED, Status.PLANNED, Status.SCHEDULED);

    @Id
    private UUID id;
    @Column(name = "owner_company_id")
    private UUID ownerCompanyId;
    private String number;
    @Column(name = "from_warehouse_id")
    private UUID fromWarehouseId;
    @Column(name = "to_warehouse_id")
    private UUID toWarehouseId;
    @Column(name = "offer_id")
    private UUID offerId;
    @Column(name = "product_name")
    private String productName;
    private int quantity;
    @Column(name = "received_quantity")
    private Integer receivedQuantity;
    @Column(name = "discrepancy_note")
    private String discrepancyNote;
    @Enumerated(EnumType.STRING)
    private Status status;
    /** MANUAL | REBALANCE. */
    private String source = "MANUAL";
    @Column(name = "proposal_id")
    private UUID proposalId;
    @Column(name = "price_net")
    private BigDecimal priceNet;
    @Column(name = "unit_cost_before")
    private BigDecimal unitCostBefore;
    @Column(name = "unit_cost_after")
    private BigDecimal unitCostAfter;
    @Column(name = "needed_by")
    private LocalDate neededBy;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "created_by")
    private String createdBy;
    @Column(name = "trip_no")
    private String tripNo;
    @Column(name = "trip_note")
    private String tripNote;
    @Column(name = "run_no")
    private String runNo;
    @Column(name = "driver_name")
    private String driverName;
    @Column(name = "vehicle_plate")
    private String vehiclePlate;
    @Column(name = "vehicle_type")
    private String vehicleType;
    @Column(name = "scheduled_at")
    private Instant scheduledAt;
    @Column(name = "issued_at")
    private Instant issuedAt;
    @Column(name = "departed_at")
    private Instant departedAt;
    private Instant eta;
    @Column(name = "received_at")
    private Instant receivedAt;
    @Column(name = "mm_out")
    private String mmOut;
    @Column(name = "mm_in")
    private String mmIn;
    @Column(name = "fail_reason")
    private String failReason;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Version
    private long version;
}
