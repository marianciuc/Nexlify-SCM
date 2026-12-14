package com.marianciuc.nexifly.billing.settlement;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.common.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A journal entry: a KP/KW cash document or a bank, card or other payment (V7 {@code payment_entries}). */
@Entity
@Table(name = "payment_entries")
@Getter
@Setter
@NoArgsConstructor
public class PaymentEntry extends AssignedIdEntity<UUID> {

    @Id
    private UUID id;
    @Column(name = "company_id")
    private UUID companyId;
    private String number;
    @Enumerated(EnumType.STRING)
    private PaymentDirection direction;
    @Enumerated(EnumType.STRING)
    private PaymentMethod method;
    @Enumerated(EnumType.STRING)
    private PaymentPurpose purpose;
    private BigDecimal amount;
    @Column(name = "allocated_amount")
    private BigDecimal allocatedAmount = Amounts.ZERO;
    @Column(name = "payment_date")
    private LocalDate paymentDate;
    @Column(name = "register_id")
    private UUID registerId;
    @Column(name = "counterparty_id")
    private UUID counterpartyId;
    @Column(name = "counterparty_name")
    private String counterpartyName;
    @Column(name = "counterparty_nip")
    private String counterpartyNip;
    @Column(name = "counterparty_address")
    private String counterpartyAddress;
    @Column(name = "party_name")
    private String partyName;
    private String description;
    @Column(name = "bank_reference")
    private String bankReference;
    @Column(name = "split_payment")
    private boolean splitPayment;
    @Column(name = "acknowledged_warnings")
    private String acknowledgedWarnings;
    @Enumerated(EnumType.STRING)
    private EntryStatus status = EntryStatus.POSTED;
    @Column(name = "reverses_entry_id")
    private UUID reversesEntryId;
    @Column(name = "cancel_reason")
    private String cancelReason;
    @Column(name = "cancelled_at")
    private Instant cancelledAt;
    @Column(name = "cancelled_by")
    private UUID cancelledBy;
    @Column(name = "cancelled_by_email")
    private String cancelledByEmail;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "created_by")
    private UUID createdBy;
    @Column(name = "created_by_email")
    private String createdByEmail;
    @Version
    private long version;

    /** The part of the amount not yet allocated (overpayment, advance without an invoice). */
    public BigDecimal unallocated() {
        return amount.subtract(allocatedAmount);
    }
}
