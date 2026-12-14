package com.marianciuc.nexifly.billing.settlement;

import java.time.Instant;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** One append-only row (immutable: Hibernate never updates it) of the finance action log (V7 {@code finance_audit}); {@code details} is JSON text. */
@Entity
@org.hibernate.annotations.Immutable
@Table(name = "finance_audit")
@Getter
@Setter
@NoArgsConstructor
public class FinanceAuditEntry extends AssignedIdEntity<UUID> {

    @Id
    private UUID id;
    @Column(name = "company_id")
    private UUID companyId;
    @Column(name = "at")
    private Instant at;
    @Column(name = "actor_id")
    private UUID actorId;
    @Column(name = "actor_email")
    private String actorEmail;
    private String action;
    @Column(name = "entity_type")
    private String entityType;
    @Column(name = "entity_id")
    private UUID entityId;
    @Column(name = "entity_number")
    private String entityNumber;
    @JdbcTypeCode(SqlTypes.JSON)
    private String details;
}
