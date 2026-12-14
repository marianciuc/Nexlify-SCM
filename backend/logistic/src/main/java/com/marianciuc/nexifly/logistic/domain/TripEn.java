package com.marianciuc.nexifly.logistic.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.common.LogisticsErrors;
import com.marianciuc.nexifly.logistic.domain.Enums.CrewMode;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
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

import static com.marianciuc.nexifly.logistic.domain.Enums.TripStatus.*;

/**
 * Trip / kurs (vault 10 §3 machine `trip`): DRAFT → APPROVED → IN_PROGRESS → COMPLETED; DRAFT|APPROVED → CANCELLED.
 * {@code number} (`TR-0412`) is the id the UI shows and uses in URLs.
 */
@Entity
@Table(name = "trips")
@Getter
@Setter
@NoArgsConstructor
public class TripEn {

    private static final Map<TripStatus, Set<TripStatus>> TRANSITIONS = Map.of(
            DRAFT, EnumSet.of(APPROVED, CANCELLED),
            APPROVED, EnumSet.of(IN_PROGRESS, CANCELLED),
            IN_PROGRESS, EnumSet.of(COMPLETED),
            COMPLETED, EnumSet.noneOf(TripStatus.class),
            CANCELLED, EnumSet.noneOf(TripStatus.class));

    @Id
    private UUID id;
    @Column(nullable = false)
    private String number;
    @Column(name = "carrier_company_id", nullable = false)
    private UUID carrierCompanyId;
    @Column(name = "run_id")
    private Long runId;
    @Column(name = "trip_date", nullable = false)
    private LocalDate tripDate;
    @Column(name = "route_slot")
    private int routeSlot = 1;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TripStatus status = DRAFT;
    @Column(name = "vehicle_id")
    private UUID vehicleId;
    @Column(nullable = false)
    private String plate;
    @Column(name = "vehicle_type_code", nullable = false)
    private String vehicleTypeCode;
    @Column(name = "vehicle_description", nullable = false)
    private String vehicleDescription;
    @Column(name = "driver_id")
    private UUID driverId;
    @Column(name = "driver_name")
    private String driverName;
    @Column(name = "depot_code", nullable = false)
    private String depotCode;
    @Column(name = "planned_km")
    private double plannedKm;
    @Column(name = "actual_km")
    private Double actualKm;
    @Column(name = "planned_duration_min")
    private int plannedDurationMin;
    @Column(name = "actual_duration_min")
    private Integer actualDurationMin;
    @Column(name = "planned_cost", nullable = false)
    private BigDecimal plannedCost = BigDecimal.ZERO;

    /** Mandatory driver breaks in the plan (HoursOfServiceCheck, vault 38 §3). */
    @Column(name = "break_minutes")
    private int breakMinutes;

    @Column(name = "driving_minutes")
    private Integer drivingMinutes;

    /** EU 561 remedy chosen by the planner (HoursOfServiceCheck / hos.CrewPlanner): solo, overnight rest, two drivers. */
    @Enumerated(EnumType.STRING)
    @Column(name = "crew_mode", nullable = false)
    private CrewMode crewMode = CrewMode.SOLO;

    /** Daily rests in the plan (included in {@code plannedDurationMin}, not paid as work). */
    @Column(name = "rest_minutes")
    private int restMinutes;

    /** JSON {mode, extendedDrivingDays, reducedRests, rests[{beforeStop, toDepot, atStop, startMin, durationMin, reduced}]}. */
    @Column(name = "rest_plan")
    private String restPlan;

    /** Overnight allowances or second driver, included in {@code plannedCost}. */
    @Column(name = "crew_extra_cost", nullable = false)
    private BigDecimal crewExtraCost = BigDecimal.ZERO;
    @Column(name = "actual_cost")
    private BigDecimal actualCost;
    @Column(name = "peak_weight_kg")
    private double peakWeightKg;
    @Column(name = "peak_ldm")
    private double peakLdm;
    @Column(name = "planned_seal")
    private String plannedSeal;
    @Column(name = "start_time", nullable = false)
    private String startTime = "06:00";
    @Column(name = "start_odometer")
    private Integer startOdometer;
    @Column(name = "end_odometer")
    private Integer endOdometer;
    @Column(name = "started_at")
    private Instant startedAt;
    @Column(name = "finished_at")
    private Instant finishedAt;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
    @Version
    private Long version;

    public static boolean canTransition(TripStatus from, TripStatus to) {
        return TRANSITIONS.getOrDefault(from, Set.of()).contains(to);
    }

    public void transitionTo(TripStatus next) {
        if (!canTransition(status, next)) {
            throw LogisticsErrors.conflict(next == CANCELLED ? "TRIP_NOT_CANCELLABLE" : "TRIP_INVALID_TRANSITION",
                    number + ": " + status + " → " + next);
        }
        status = next;
    }
}
