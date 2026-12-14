package com.marianciuc.nexifly.integration.registry;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import lombok.Setter;

/** {@code registry_checks}: one KYB check per verification case (note 37 §9). */
@Entity
@Table(name = "registry_checks")
@Getter
@Setter
public class RegistryCheckEn {

    @Id
    private UUID id;
    @Column(name = "case_id")
    private UUID caseId;
    @Column(name = "company_id")
    private UUID companyId;
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(length = 10)
    private String nip;
    private String iban;
    @Column(name = "eu_trade")
    private boolean euTrade;
    private String purpose;
    private boolean refresh;
    /** RUNNING | COMPLETED | PARTIAL */
    private String status;
    /** MOCK | LIVE (LIVE when at least one registry was asked live) */
    private String mode;
    /** JSON array of {@link RegistryResult} */
    private String results;
    /** Guards concurrent executions (immediate run vs. sweeper): only the current token may complete the row. */
    @Column(name = "run_token")
    private UUID runToken;
    private int runs;
    @Column(name = "correlation_id")
    private UUID correlationId;
    @Column(name = "requested_at")
    private Instant requestedAt;
    @Column(name = "started_at")
    private Instant startedAt;
    @Column(name = "completed_at")
    private Instant completedAt;
}
