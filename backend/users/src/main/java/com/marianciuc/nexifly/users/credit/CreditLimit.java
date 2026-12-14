package com.marianciuc.nexifly.users.credit;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * Credit limit of a buyer company ({@code users.credit_limits}, V8/V11) — the single source of the limit (vault 07 §2,
 * 32 §4). It backs the deferred-payment rule R7 ({@code CreditLimit.used + gross ≤ limit}, vault 36 §4, REQ-019
 * 🗓️). Not to be confused with billing's credit <em>profile</em> ({@code /companies/me/credit-profile}: KYB tier +
 * credit tier A–D from the payment history), which billing computes and owns.
 */
@Entity
@Table(name = "credit_limits")
@Getter
@Setter
public class CreditLimit {

    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID companyId;
    @Column(name = "credit_limit", nullable = false, precision = 15, scale = 2)
    private BigDecimal creditLimit;
    @Column(name = "credit_used", nullable = false, precision = 15, scale = 2)
    private BigDecimal creditUsed;
    @Column(nullable = false, length = 10)
    private String currency;
    @Column(length = 100)
    private String approvedBy;
    private Instant approvedAt;
    private String notes;
    @Column(nullable = false)
    private Instant createdAt;
    private Instant updatedAt;
}
