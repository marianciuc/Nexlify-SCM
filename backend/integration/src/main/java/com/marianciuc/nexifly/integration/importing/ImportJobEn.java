package com.marianciuc.nexifly.integration.importing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

/** Import job, status machine of spec 24 §4.1. */
@Entity
@Table(name = "import_jobs")
@Getter
@Setter
public class ImportJobEn {

    public static final String RECEIVED = "RECEIVED";
    public static final String VALIDATING = "VALIDATING";
    public static final String APPLYING = "APPLYING";
    public static final String COMPLETED = "COMPLETED";
    public static final String COMPLETED_WITH_ERRORS = "COMPLETED_WITH_ERRORS";
    public static final String REJECTED = "REJECTED";
    public static final String FAILED = "FAILED";
    public static final Set<String> TERMINAL = Set.of(COMPLETED, COMPLETED_WITH_ERRORS, REJECTED, FAILED);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "company_id")
    private UUID companyId;
    @Column(name = "connection_id")
    private UUID connectionId;
    private String kind;
    @Column(name = "file_name")
    private String fileName;
    @Column(name = "size_bytes")
    private long sizeBytes;
    @Column(name = "file_sha256")
    private String fileSha256;
    private String content;
    @Column(name = "dry_run")
    private boolean dryRun;
    @Column(name = "idempotency_key")
    private String idempotencyKey;
    @Column(name = "mapping_version")
    private Integer mappingVersion;
    private String status;
    @Column(name = "total_rows")
    private Integer totalRows;
    @Column(name = "created_count")
    private int createdCount;
    @Column(name = "updated_count")
    private int updatedCount;
    @Column(name = "skipped_count")
    private int skippedCount;
    @Column(name = "error_count")
    private int errorCount;
    private int progress;
    @Column(name = "failure_message")
    private String failureMessage;
    @Column(name = "correlation_id")
    private String correlationId;
    /** Report of an opening-stock import (kind OPENING_STOCK), JSON; other kinds keep their rows in import_job_rows. */
    @Column(name = "result_json")
    private String resultJson;
    @Column(name = "lease_until")
    private Instant leaseUntil;
    @Column(name = "created_by")
    private String createdBy;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "started_at")
    private Instant startedAt;
    @Column(name = "finished_at")
    private Instant finishedAt;

    public boolean isTerminal() {
        return TERMINAL.contains(status);
    }
}
