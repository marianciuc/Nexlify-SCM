package com.marianciuc.nexifly.integration.importing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** External id of a connection → internal id, with the hash of the last applied content (spec 24 §5.1 level 3). */
@Entity
@Table(name = "external_refs")
@IdClass(ExternalRefEn.Key.class)
@Getter
@Setter
public class ExternalRefEn {

    @Id
    @Column(name = "connection_id")
    private UUID connectionId;
    @Id
    private String entity;
    @Id
    @Column(name = "external_id")
    private String externalId;
    @Column(name = "internal_id")
    private String internalId;
    @Column(name = "content_hash")
    private String contentHash;
    @Column(name = "updated_at")
    private Instant updatedAt;

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    public static class Key implements Serializable {
        private UUID connectionId;
        private String entity;
        private String externalId;
    }
}
