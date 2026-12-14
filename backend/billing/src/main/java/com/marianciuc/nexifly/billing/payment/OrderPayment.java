package com.marianciuc.nexifly.billing.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import com.marianciuc.nexifly.billing.common.AssignedIdEntity;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * "Pay the order" (DLG-108, vault 11 §4.2a): one checkout over the order's open invoices. {@code status} is the
 * frontend's {@code PaymentStatus} (PENDING | PROCESSING | SUCCEEDED | FAILED | CANCELLED); {@code method} is
 * {@code card | p24 | transfer}.
 */
@Entity
@Table(name = "order_payments")
@Getter
@Setter
@NoArgsConstructor
public class OrderPayment extends AssignedIdEntity<UUID> {

    public static final String PENDING = "PENDING";
    public static final String PROCESSING = "PROCESSING";
    public static final String SUCCEEDED = "SUCCEEDED";
    public static final String FAILED = "FAILED";
    public static final String CANCELLED = "CANCELLED";

    @Id
    private UUID id;
    @Column(name = "order_id")
    private UUID orderId;
    @Column(name = "order_number")
    private String orderNumber;
    @Column(name = "buyer_company_id")
    private UUID buyerCompanyId;
    @Column(name = "seller_name")
    private String sellerName;
    private BigDecimal amount;
    private String method;
    private String status;
    private boolean partial;
    @Column(name = "payer_email")
    private String payerEmail;
    @Column(name = "card_last4")
    private String cardLast4;
    private String gateway;
    @Column(name = "stripe_session_id")
    private String stripeSessionId;
    @Column(name = "stripe_payment_intent_id")
    private String stripePaymentIntentId;
    @Column(name = "checkout_url")
    private String checkoutUrl;
    @Column(name = "failure_code")
    private String failureCode;
    @Column(name = "idempotency_key")
    private String idempotencyKey;
    @Column(name = "created_by")
    private UUID createdBy;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "expires_at")
    private Instant expiresAt;
    @Column(name = "completed_at")
    private Instant completedAt;
    @Version
    private long version;

    public boolean isOpen() {
        return PENDING.equals(status) || PROCESSING.equals(status);
    }
}
