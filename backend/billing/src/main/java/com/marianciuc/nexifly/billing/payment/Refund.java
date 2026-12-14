package com.marianciuc.nexifly.billing.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import com.marianciuc.nexifly.billing.common.AssignedIdEntity;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * One refund part. {@code mode} STRIPE (automatic {@code Refund.create}) or MANUAL (bank transfer back or a dispute
 * refund the finance officer executes, SCR-608). {@code status} TO_DO → PROCESSING → REFUNDED | FAILED.
 */
@Entity
@Table(name = "refunds")
@Getter
@Setter
@NoArgsConstructor
public class Refund extends AssignedIdEntity<UUID> {

    public static final String TO_DO = "TO_DO";
    public static final String PROCESSING = "PROCESSING";
    public static final String REFUNDED = "REFUNDED";
    public static final String FAILED = "FAILED";

    @Id
    private UUID id;
    private String number;
    @Column(name = "order_id")
    private UUID orderId;
    @Column(name = "order_number")
    private String orderNumber;
    @Column(name = "payment_id")
    private UUID paymentId;
    private String basis;
    @Column(name = "basis_kind")
    private String basisKind;
    @Column(name = "buyer_company_id")
    private UUID buyerCompanyId;
    @Column(name = "buyer_name")
    private String buyerName;
    private BigDecimal amount;
    @Column(name = "card_last4")
    private String cardLast4 = "";
    private String mode;
    private String status;
    private String reason;
    @Column(name = "stripe_refund_id")
    private String stripeRefundId;
    @Column(name = "executed_by")
    private UUID executedBy;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "refunded_at")
    private Instant refundedAt;
}
