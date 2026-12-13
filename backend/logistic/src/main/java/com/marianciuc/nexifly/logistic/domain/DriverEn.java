package com.marianciuc.nexifly.logistic.domain;

import java.time.Instant;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.Enums.DriverSource;
import com.marianciuc.nexifly.logistic.domain.Enums.DriverStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A DRIVER account of the carrier; bound to its user account by {@code user_id} (partner fleets, from user events) or, on the platform path only, on first use by e-mail. */
@Entity
@Table(name = "drivers")
@Getter
@Setter
@NoArgsConstructor
public class DriverEn {
    @Id
    private UUID id;
    @Column(nullable = false)
    private String slug;
    @Column(name = "carrier_company_id", nullable = false)
    private UUID carrierCompanyId;
    @Column(name = "user_id")
    private UUID userId;
    @Column(nullable = false)
    private String name;
    @Column(nullable = false)
    private String phone;
    @Column(nullable = false)
    private String email;
    @Column(name = "depot_code")
    private String depotCode;
    /** Driving licence categories kept on the driver card, comma separated ("B,C"); empty when not set. */
    @Column(nullable = false)
    private String categories = "";
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DriverStatus status = DriverStatus.INVITED;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DriverSource source = DriverSource.INVITATION;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();
}
