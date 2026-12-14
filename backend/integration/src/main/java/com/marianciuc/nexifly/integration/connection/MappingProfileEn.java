package com.marianciuc.nexifly.integration.connection;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

/** Versioned mapping profile (spec 24 §5.2); a save creates a new version, jobs remember the version they used. */
@Entity
@Table(name = "mapping_profiles")
@Getter
@Setter
public class MappingProfileEn {

    @Id
    private UUID id;
    @Column(name = "connection_id")
    private UUID connectionId;
    private String entity;
    private int version;
    @Column(name = "file_name")
    private String fileName;
    private String separator;
    private String encoding;
    @Column(name = "sample_rows")
    private int sampleRows;
    @Column(name = "columns_json")
    private String columnsJson;
    @Column(name = "saved_at")
    private Instant savedAt;
}
