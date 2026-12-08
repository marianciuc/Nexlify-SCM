package com.marianciuc.nexifly.billing.settlement;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** "From payment P to target T the amount a" (V7 {@code payment_allocations}); released rows stay as history. */
@Entity
@Table(name = "payment_allocations")
@Getter
@Setter
@NoArgsConstructor
public class PaymentAllocation extends AssignedIdEntity<UUID> {

    @Id
    private UUID id;
    @Column(name = "company_id")
    private UUID companyId;
    @Column(name = "payment_id")
    private UUID paymentId;
    @Enumerated(EnumType.STRING)
    @Column(name = "target_type")
    private AllocationTargetType targetType;
    @Column(name = "invoice_id")
    private UUID invoiceId;
    @Column(name = "purchase_invoice_id")
    private UUID purchaseInvoiceId;
    @Column(name = "target_payment_id")
    private UUID targetPaymentId;
    private BigDecimal amount;
    @Enumerated(EnumType.STRING)
    private AllocationStatus status = AllocationStatus.LIVE;
    @Enumerated(EnumType.STRING)
    private AllocationOrigin origin;
    @Column(name = "replaces_allocation_id")
    private UUID replacesAllocationId;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "created_by")
    private UUID createdBy;
    @Column(name = "created_by_email")
    private String createdByEmail;
    @Column(name = "released_at")
    private Instant releasedAt;
    @Column(name = "released_by")
    private UUID releasedBy;
    @Column(name = "released_by_email")
    private String releasedByEmail;
    @Column(name = "release_reason")
    private String releaseReason;
    @Enumerated(EnumType.STRING)
    @Column(name = "release_origin")
    private AllocationOrigin releaseOrigin;
}
