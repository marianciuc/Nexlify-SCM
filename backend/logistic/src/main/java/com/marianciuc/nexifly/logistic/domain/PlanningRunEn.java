package com.marianciuc.nexifly.logistic.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.common.LogisticsErrors;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import com.marianciuc.nexifly.logistic.domain.Enums.RunStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.RunTrigger;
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

/** Planning run (vault 21 §6, ADR-015): QUEUED → MATRIX → SOLVING → PROPOSED → APPROVED | REJECTED; FAILED. */
@Entity
@Table(name = "planning_runs")
@Getter
@Setter
@NoArgsConstructor
public class PlanningRunEn {
    @Id
    private Long id;
    @Column(name = "carrier_company_id", nullable = false)
    private UUID carrierCompanyId;
    @Column(name = "delivery_date", nullable = false)
    private LocalDate deliveryDate;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RunStatus status = RunStatus.QUEUED;
    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_kind", nullable = false)
    private RunTrigger trigger = RunTrigger.MANUAL;
    @Enumerated(EnumType.STRING)
    @Column(name = "matrix_source", nullable = false)
    private MatrixSource matrixSource = MatrixSource.FALLBACK;
    @Column(nullable = false)
    private String params;
    @Column(name = "shipments_count")
    private int shipmentsCount;
    @Column(nullable = false)
    private String unassigned = "[]";
    @Column(name = "solo_cost", nullable = false)
    private BigDecimal soloCost = BigDecimal.ZERO;
    @Column(name = "plan_cost", nullable = false)
    private BigDecimal planCost = BigDecimal.ZERO;
    /** VRP (jsprit) or SOLO_TRIPS (one trip per shipment was cheaper, V7). */
    @Column(name = "plan_basis", nullable = false)
    private String planBasis = "VRP";
    /** PLAN_ABOVE_SOLO when the plan still costs more than the solo trips (V7); {@code null} otherwise. */
    @Column(name = "cost_warning")
    private String costWarning;
    @Column(name = "naive_km")
    private double naiveKm;
    @Column(name = "plan_km")
    private double planKm;
    @Column(name = "co2_kg")
    private double co2Kg;
    @Column(name = "naive_co2_kg")
    private double naiveCo2Kg;
    private Integer progress;
    @Column(name = "solve_millis")
    private Long solveMillis;
    private String error;
    @Column(name = "reject_reason")
    private String rejectReason;
    @Column(name = "reject_comment")
    private String rejectComment;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
    @Column(name = "computed_at")
    private Instant computedAt;
    @Column(name = "decided_at")
    private Instant decidedAt;
    @Column(name = "requested_by_id")
    private UUID requestedById;
    @Column(name = "requested_by_email")
    private String requestedByEmail;
    @Column(name = "decided_by_email")
    private String decidedByEmail;
    @Version
    private Long version;

    /** 409 {@code PLANNING_RUN_NOT_PROPOSED} unless the run waits for the dispatcher. */
    public void requireProposed() {
        if (status != RunStatus.PROPOSED) {
            throw LogisticsErrors.conflict("PLANNING_RUN_NOT_PROPOSED", status.name());
        }
    }
}
