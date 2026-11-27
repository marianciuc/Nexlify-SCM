package com.marianciuc.nexifly.users.domain;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * KYB document (vault 37 §3.1/§9), one row per (company, type); a new upload of the same type replaces it. Only the
 * metadata is mapped here: the bytes ({@code content bytea}) are written and read through the kyb
 * {@code CompanyDocumentContentStore} port, so listing documents never loads files. {@code mime} is detected from the
 * file signature, {@code sha256} is the hex digest of the stored bytes; both are {@code null} on rows uploaded before
 * V12 (metadata only).
 */
@Entity
@Table(name = "company_documents")
@Getter
@Setter
public class CompanyDocument {

    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID companyId;
    private UUID caseId;
    /** KRS_EXTRACT | POWER_OF_ATTORNEY | BANK_CONFIRMATION (company uploads) */
    @Column(nullable = false)
    private String type;
    /** UPLOADED | ACCEPTED | REJECTED */
    @Column(nullable = false)
    private String status;
    private String fileName;
    private Long sizeBytes;
    /** application/pdf | image/jpeg | image/png (from the magic bytes) */
    private String mime;
    private String sha256;
    private String note;
    @Column(nullable = false)
    private Instant addedAt;
}
