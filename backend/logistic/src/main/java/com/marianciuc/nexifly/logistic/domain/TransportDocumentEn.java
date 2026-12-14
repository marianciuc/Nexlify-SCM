package com.marianciuc.nexifly.logistic.domain;

import java.time.Instant;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.Enums.DocumentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "transport_documents")
@Getter
@Setter
@NoArgsConstructor
public class TransportDocumentEn {
    @Id
    private UUID id;
    @Column(nullable = false)
    private String number;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DocumentKind kind;
    @Column(name = "carrier_company_id", nullable = false)
    private UUID carrierCompanyId;
    @Column(name = "trip_id", nullable = false)
    private UUID tripId;
    @Column(name = "stop_seq")
    private Integer stopSeq;
    @Column(name = "stop_name")
    private String stopName;
    @Column(name = "shipment_id")
    private UUID shipmentId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DocumentStatus status;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
}
