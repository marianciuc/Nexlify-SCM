package com.marianciuc.nexifly.logistic.pod;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Basic;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** One PoD photo of a delivery stop (table {@code proof_of_delivery_photos}, V8). */
@Entity
@Table(name = "proof_of_delivery_photos")
@Getter
@Setter
@NoArgsConstructor
public class PodPhotoEn {
    @Id
    private UUID id;
    @Column(name = "stop_id", nullable = false)
    private UUID stopId;
    @Column(name = "trip_id", nullable = false)
    private UUID tripId;
    @Column(nullable = false)
    private int seq;
    @Column(name = "content_type", nullable = false)
    private String contentType;
    @Column(name = "size_bytes", nullable = false)
    private int sizeBytes;
    @Column(nullable = false)
    private String sha256;
    @Column(name = "file_name")
    private String fileName;
    @Basic(fetch = FetchType.LAZY)
    @Column(nullable = false, columnDefinition = "bytea")
    private byte[] content;
    @Column(name = "uploaded_by", nullable = false)
    private UUID uploadedBy;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
