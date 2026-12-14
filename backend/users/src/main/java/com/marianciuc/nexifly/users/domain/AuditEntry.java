package com.marianciuc.nexifly.users.domain;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Immutable audit row ({@code platform/admin-ops-types.ts:AuditEntry}). */
@Entity
@Table(name = "audit_entries")
@Getter
@Setter
public class AuditEntry {

    @Id
    private UUID id;
    @Column(nullable = false)
    private Instant at;
    @Column(nullable = false)
    private String actor;
    /** Platform role short code (ADM, VER, …) or null for the system. */
    private String role;
    @Column(nullable = false)
    private String action;
    @Column(nullable = false)
    private String object;
    @Column(nullable = false)
    private String correlationId;
}
