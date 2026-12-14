package com.marianciuc.nexifly.users.domain;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "company_locations")
@Getter
@Setter
public class CompanyLocation {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false)
    private UUID companyId;

    @Column(name = "location_name", nullable = false)
    private String name;

    @Column(nullable = false)
    private String street;

    @Column(name = "zip", nullable = false)
    private String postalCode;

    @Column(nullable = false)
    private String city;

    @Column(nullable = false)
    private String country = "PL";

    private String contact;
    private String receivingWindow;
    private boolean liftRequired;

    @Column(name = "is_default", nullable = false)
    private boolean defaultAddress;

    private Double latitude;
    private Double longitude;

    @Column(nullable = false)
    private Instant createdAt;
    private Instant updatedAt;

    @Version
    private long version;
}
