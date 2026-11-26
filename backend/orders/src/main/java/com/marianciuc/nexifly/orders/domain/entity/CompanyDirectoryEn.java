package com.marianciuc.nexifly.orders.domain.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Projection of companies (user-events, offer seller snapshots, seed) for guards and response names. */
@Entity
@Table(name = "company_directory")
@Getter
@Setter
@NoArgsConstructor
public class CompanyDirectoryEn {
    @Id
    private UUID companyId;
    private String name;
    private String legalName;
    private String nip;
    private String city;
    private String address;
    private String status;
    private Instant createdAt;
    private Instant updatedAt;
}
