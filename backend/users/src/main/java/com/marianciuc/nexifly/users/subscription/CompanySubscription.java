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

/**
 * Plan and modules of a company (WS-0, {@code company_subscriptions}, V13). {@code version} is the entitlements
 * version carried by CompanyEntitlementsChanged and is bumped by hand on every change (deliberately not
 * {@code @Version}: marking a row published must not bump it); {@code publishedVersion < version} = event pending.
 */
@Entity
@Table(name = "company_subscriptions")
@Getter
@Setter
public class CompanySubscription {

    @Id
    private UUID companyId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Plan plan;

    /** {@code PlanModule} codes. */
    @Convert(converter = CsvSetConverter.class)
    @Column(nullable = false)
    private Set<String> modules = new LinkedHashSet<>();

    @Column(nullable = false)
    private Instant changedAt;
    private String changedBy;

    @Column(nullable = false)
    private long publishedVersion;

    @Column(nullable = false)
    private long version;
}
