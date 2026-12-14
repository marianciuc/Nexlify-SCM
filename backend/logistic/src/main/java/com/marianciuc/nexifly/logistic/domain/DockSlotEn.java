package com.marianciuc.nexifly.logistic.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.Enums.DockSlotStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Loading slot at a seller's dock, produced by an approved trip (vault 38 §4). */
@Entity
@Table(name = "dock_slots")
@Getter
@Setter
@NoArgsConstructor
public class DockSlotEn {
    @Id
    private UUID id;
    @Column(name = "carrier_company_id", nullable = false)
    private UUID carrierCompanyId;
    @Column(name = "slot_date", nullable = false)
    private LocalDate slotDate;
    @Column(name = "warehouse_id")
    private UUID warehouseId;
    @Column(name = "warehouse_owner_id")
    private UUID warehouseOwnerId;
    @Column(name = "warehouse_label", nullable = false)
    private String warehouseLabel;
    @Column(nullable = false)
    private String dock;
    @Column(name = "start_at", nullable = false)
    private Instant startAt;
    @Column(name = "end_at", nullable = false)
    private Instant endAt;
    @Column(name = "trip_id")
    private UUID tripId;
    @Column(name = "stop_id")
    private UUID stopId;
    private String ref;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DockSlotStatus status = DockSlotStatus.PROPOSED;
    private boolean infeasible;
    @Column(name = "requested_start")
    private Instant requestedStart;
    @Column(name = "requested_end")
    private Instant requestedEnd;
    @Column(name = "requested_reason")
    private String requestedReason;
    @Column(name = "seal_no")
    private String sealNo;
    @Column(name = "short_reason")
    private String shortReason;
    @Column(nullable = false)
    private String scanned = "[]";
    @Column(name = "foreign_scans", nullable = false)
    private String foreignScans = "[]";
    @Column(name = "reminded_at")
    private Instant remindedAt;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
    @Version
    private Long version;
}
