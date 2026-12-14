package com.marianciuc.nexifly.logistic.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Editable EU 561 crew rates per carrier (V6, {@code crew.CrewRatesService}). No row → the
 * {@code nexlify.logistic.crew.*} defaults apply.
 */
@Entity
@Table(name = "crew_rates")
@Getter
@Setter
@NoArgsConstructor
public class CrewRatesEn {
    @Id
    @Column(name = "carrier_company_id")
    private UUID carrierCompanyId;
    @Column(name = "overnight_allowance", nullable = false)
    private BigDecimal overnightAllowance;
    @Column(name = "second_driver_per_hour", nullable = false)
    private BigDecimal secondDriverPerHour;
    @Column(name = "overtime_factor", nullable = false)
    private BigDecimal overtimeFactor;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
