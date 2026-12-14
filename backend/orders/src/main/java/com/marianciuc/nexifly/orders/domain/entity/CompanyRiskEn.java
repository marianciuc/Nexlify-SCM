package com.marianciuc.nexifly.orders.domain.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Projection of analytics-events CompanyRiskScored (note 36 §6). */
@Entity
@Table(name = "company_risk")
@Getter
@Setter
@NoArgsConstructor
public class CompanyRiskEn {
    @Id
    private UUID companyId;
    private String tier;
    private BigDecimal score;
    private Integer ageDays;
    private Instant computedAt;
}
