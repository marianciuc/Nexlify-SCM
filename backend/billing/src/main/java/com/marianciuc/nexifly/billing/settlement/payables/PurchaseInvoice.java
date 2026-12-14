package com.marianciuc.nexifly.billing.settlement.payables;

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

/**
 * A supplier invoice, or a supplier's correction of one (V8 {@code purchase_invoices}). {@code adjustments} and
 * {@code settled} of an {@code INVOICE} change only through this versioned entity under the company lock (§5.12).
 */
@Entity
@Table(name = "purchase_invoices")
@Getter
@Setter
@NoArgsConstructor
public class PurchaseInvoice extends AssignedIdEntity<UUID> {

    public static final String INVOICE = "INVOICE";
    public static final String CORRECTION = "CORRECTION";
    public static final String REGISTERED = "REGISTERED";
    public static final String CANCELLED = "CANCELLED";

    @Id
    private UUID id;
    @Column(name = "company_id")
    private UUID companyId;
    private String kind = INVOICE;
    @Column(name = "corrects_id")
    private UUID correctsId;
    @Column(name = "counterparty_id")
    private UUID counterpartyId;
    @Column(name = "counterparty_name")
    private String counterpartyName;
    @Column(name = "counterparty_nip")
    private String counterpartyNip;
    private String number;
    @Column(name = "ksef_number")
    private String ksefNumber;
    @Column(name = "issue_date")
    private LocalDate issueDate;
    @Column(name = "received_date")
    private LocalDate receivedDate;
    @Column(name = "due_date")
    private LocalDate dueDate;
    private BigDecimal net;
    private BigDecimal vat;
    private BigDecimal gross;
    @Column(name = "split_payment")
    private boolean splitPayment;
    @Column(name = "adjustments_amount")
    private BigDecimal adjustments = Amounts.ZERO;
    @Column(name = "settled_amount")
    private BigDecimal settled = Amounts.ZERO;
    @Column(name = "purchase_order_id")
    private UUID purchaseOrderId;
    @Column(name = "purchase_order_number")
    private String purchaseOrderNumber;
    private String note;
    private String reason;
    private String status = REGISTERED;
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
    @Column(name = "cancelled_at")
    private Instant cancelledAt;
    @Column(name = "cancelled_by")
    private UUID cancelledBy;
    @Column(name = "cancelled_by_email")
    private String cancelledByEmail;
    @Column(name = "cancel_reason")
    private String cancelReason;
    @Version
    private long version;

    public boolean isInvoice() {
        return INVOICE.equals(kind);
    }

    public boolean isRegistered() {
        return REGISTERED.equals(status);
    }

    /** gross + adjustments: what is owed to the supplier after every live correction (may be negative). */
    public BigDecimal payable() {
        return Amounts.scale(gross.add(adjustments == null ? Amounts.ZERO : adjustments));
    }

    /** payable − settled: positive is owed to the supplier, negative is owed to us (to be refunded). */
    public BigDecimal open() {
        return payable().subtract(Amounts.scale(settled));
    }
}
