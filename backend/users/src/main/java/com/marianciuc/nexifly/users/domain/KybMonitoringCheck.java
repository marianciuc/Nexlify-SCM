package com.marianciuc.nexifly.users.domain;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** One registry-monitoring request for a VERIFIED company (note 37 §6); its id is the integration {@code caseId}. */
@Entity
@Table(name = "kyb_monitoring_checks")
@Getter
@Setter
public class KybMonitoringCheck {

    @Id
    private UUID id;
    private UUID companyId;
    private Instant requestedAt;
    private Instant dispatchedAt;
    private Instant completedAt;
    private UUID registryCheckId;
    /** NO_CHANGE | REVERIFICATION_DUE | BLOCKED | SKIPPED */
    private String outcome;
    private String changes;
}
