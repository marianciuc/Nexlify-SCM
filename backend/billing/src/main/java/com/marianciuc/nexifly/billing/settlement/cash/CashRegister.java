package com.marianciuc.nexifly.billing.settlement.cash;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.common.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A PLN cash register (V7 {@code cash_registers}); {@code balance} is a cache kept in step with posted documents. */
@Entity
@Table(name = "cash_registers")
@Getter
@Setter
@NoArgsConstructor
public class CashRegister extends AssignedIdEntity<UUID> {

    public static final String ACTIVE = "ACTIVE";
    public static final String ARCHIVED = "ARCHIVED";

    @Id
    private UUID id;
    @Column(name = "company_id")
    private UUID companyId;
    private String code;
    private String name;
    private String currency = "PLN";
    @Column(name = "opening_date")
    private LocalDate openingDate;
    @Column(name = "opening_balance")
    private BigDecimal openingBalance = Amounts.ZERO;
    private BigDecimal balance = Amounts.ZERO;
    private String status = ACTIVE;
    private String note;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "created_by")
    private UUID createdBy;
    @Column(name = "created_by_email")
    private String createdByEmail;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Column(name = "updated_by")
    private UUID updatedBy;
    @Column(name = "updated_by_email")
    private String updatedByEmail;
    @Version
    private long version;
}
