package com.marianciuc.nexifly.integration.export;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "export_jobs")
@Getter
@Setter
public class ExportJobEn {

    @Id
    private UUID id;
    @Column(name = "company_id")
    private UUID companyId;
    private String kind;
    /** Display period: {@code 10.2026} or a day {@code 21.11.2026}. */
    private String period;
    private String format;
    @Column(name = "file_name")
    private String fileName;
    private byte[] content;
    @Column(name = "size_kb")
    private int sizeKb;
    private String status;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "created_by")
    private UUID createdBy;
}
