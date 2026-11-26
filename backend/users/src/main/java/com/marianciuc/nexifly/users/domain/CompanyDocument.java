package com.marianciuc.nexifly.users.domain;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** KYB document metadata (the UI sends JSON metadata only, map §14.10). One row per (company, type). */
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
    /** KRS_EXTRACT | NIP_REGON | POWER_OF_ATTORNEY | BANK_CONFIRMATION */
    @Column(nullable = false)
    private String type;
    /** UPLOADED | ACCEPTED | REJECTED */
    @Column(nullable = false)
    private String status;
    private String fileName;
    private Long sizeBytes;
    private String note;
    @Column(nullable = false)
    private Instant addedAt;
}
