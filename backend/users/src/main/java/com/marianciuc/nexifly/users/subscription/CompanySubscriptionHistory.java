package com.marianciuc.nexifly.users.subscription;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.plan.Plan;
import com.marianciuc.nexifly.users.support.CsvSetConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** One row per plan/module change ({@code company_subscription_history}, V13); {@code fromPlan} null = new row. */
@Entity
@Table(name = "company_subscription_history")
@Getter
@Setter
public class CompanySubscriptionHistory {

    @Id
    private UUID id;

    @Column(nullable = false)
    private UUID companyId;

    @Enumerated(EnumType.STRING)
    private Plan fromPlan;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Plan toPlan;

    @Convert(converter = CsvSetConverter.class)
    private Set<String> fromModules;

    @Convert(converter = CsvSetConverter.class)
    @Column(nullable = false)
    private Set<String> toModules = new LinkedHashSet<>();

    @Column(nullable = false)
    private Instant changedAt;
    private String changedBy;
}
