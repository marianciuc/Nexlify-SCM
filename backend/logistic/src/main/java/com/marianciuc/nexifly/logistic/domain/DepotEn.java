package com.marianciuc.nexifly.logistic.domain;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "depots")
@Getter
@Setter
@NoArgsConstructor
public class DepotEn {
    @Id
    private UUID id;
    @Column(name = "carrier_company_id", nullable = false)
    private UUID carrierCompanyId;
    @Column(nullable = false)
    private String code;
    @Column(nullable = false)
    private String name;
    @Column(nullable = false)
    private String address;
    private double lat;
    private double lng;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
}
