package com.marianciuc.nexifly.logistic.domain;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** DLG-401 run parameters per carrier. */
@Entity
@Table(name = "planning_params")
@Getter
@Setter
@NoArgsConstructor
public class PlanningParamsEn {
    @Id
    @Column(name = "carrier_company_id")
    private UUID carrierCompanyId;
    @Column(name = "time_limit_s")
    private int timeLimitS;
    @Column(nullable = false)
    private String depot;
    /** Comma separated VAN/TRUCK/SEMI. */
    @Column(name = "vehicle_types", nullable = false)
    private String vehicleTypes;
    @Column(name = "include_backhauls")
    private boolean includeBackhauls;
}
