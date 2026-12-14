package com.marianciuc.nexifly.billing.finance;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import com.marianciuc.nexifly.billing.common.AssignedIdEntity;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A credit line of the platform bank statement (MT940 import) waiting for reconciliation (SCR-604). */
@Entity
@Table(name = "bank_transfers")
@Getter
@Setter
@NoArgsConstructor
public class BankTransfer extends AssignedIdEntity<UUID> {

    @Id
    private UUID id;
    @Column(name = "booked_at")
    private LocalDate bookedAt;
    @Column(name = "sender_account")
    private String senderAccount;
    @Column(name = "sender_name")
    private String senderName;
    private String title;
    private BigDecimal amount;
    @Column(name = "suggested_invoice")
    private String suggestedInvoice;
    @Column(name = "assigned_invoice")
    private String assignedInvoice;
    private BigDecimal overpayment;
    private String status;
    @Column(name = "imported_at")
    private Instant importedAt;
    @Column(name = "assigned_at")
    private Instant assignedAt;
    @Column(name = "assigned_by")
    private UUID assignedBy;
}
