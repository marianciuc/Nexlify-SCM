package com.marianciuc.nexifly.integration.importing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Setter;

/** One file row: {@code PENDING → APPLIED | SKIPPED_DUPLICATE | FAILED_VALIDATION | FAILED_DOMAIN | RETRYING}. */
@Entity
@Table(name = "import_job_rows")
@IdClass(ImportRowEn.Key.class)
@Getter
@Setter
public class ImportRowEn {

    public static final String PENDING = "PENDING";
    public static final String APPLIED = "APPLIED";
    public static final String SKIPPED_DUPLICATE = "SKIPPED_DUPLICATE";
    /** Dry run: the row is valid, nothing was written. */
    public static final String VALIDATED = "VALIDATED";
    public static final String FAILED_VALIDATION = "FAILED_VALIDATION";
    public static final String FAILED_DOMAIN = "FAILED_DOMAIN";
    public static final String RETRYING = "RETRYING";

    @Id
    @Column(name = "job_id")
    private Long jobId;
    @Id
    @Column(name = "row_no")
    private int rowNo;
    private String sku;
    @Column(name = "raw_json")
    private String rawJson;
    @Column(name = "normalized_json")
    private String normalizedJson;
    @Column(name = "idempotency_key")
    private String idempotencyKey;
    @Column(name = "content_hash")
    private String contentHash;
    private String status;
    /** CREATED / UPDATED for applied rows. */
    private String outcome;
    @Column(name = "error_code")
    private String errorCode;
    @Column(name = "error_column")
    private String errorColumn;
    @Column(name = "error_message")
    private String errorMessage;
    @Column(name = "error_detail")
    private String errorDetail;
    private int attempts;

    public boolean isFailed() {
        return FAILED_VALIDATION.equals(status) || FAILED_DOMAIN.equals(status);
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    public static class Key implements Serializable {
        private Long jobId;
        private int rowNo;
    }
}
