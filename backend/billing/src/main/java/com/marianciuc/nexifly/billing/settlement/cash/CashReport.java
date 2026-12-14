package com.marianciuc.nexifly.billing.settlement.cash;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A cash report, raport kasowy (V7 {@code cash_reports}): the closing of a register's period. */
@Entity
@Table(name = "cash_reports")
@Getter
@Setter
@NoArgsConstructor
public class CashReport extends AssignedIdEntity<UUID> {

    public static final String CLOSED = "CLOSED";
    public static final String REOPENED = "REOPENED";

    @Id
    private UUID id;
    @Column(name = "company_id")
    private UUID companyId;
    @Column(name = "register_id")
    private UUID registerId;
    private String number;
    @Column(name = "period_from")
    private LocalDate periodFrom;
    @Column(name = "period_to")
    private LocalDate periodTo;
    @Column(name = "opening_balance")
    private BigDecimal openingBalance;
    @Column(name = "total_in")
    private BigDecimal totalIn;
    @Column(name = "total_out")
    private BigDecimal totalOut;
    @Column(name = "closing_balance")
    private BigDecimal closingBalance;
    @Column(name = "document_count")
    private int documentCount;
    private String status = CLOSED;
    @Column(name = "closed_at")
    private Instant closedAt;
    @Column(name = "closed_by")
    private UUID closedBy;
    @Column(name = "closed_by_email")
    private String closedByEmail;
    @Column(name = "reopened_at")
    private Instant reopenedAt;
    @Column(name = "reopened_by")
    private UUID reopenedBy;
    @Column(name = "reopened_by_email")
    private String reopenedByEmail;
    @Column(name = "reopen_reason")
    private String reopenReason;
    @Version
    private long version;
}
