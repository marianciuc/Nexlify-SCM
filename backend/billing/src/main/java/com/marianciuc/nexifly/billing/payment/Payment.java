package com.marianciuc.nexifly.billing.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import com.marianciuc.nexifly.billing.common.AssignedIdEntity;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Money allocated to one invoice (vault 11 §2): PENDING → SUCCEEDED | FAILED; SUCCEEDED → PARTIALLY_REFUNDED → REFUNDED. */
@Entity
@Table(name = "payments")
@Getter
@Setter
@NoArgsConstructor
public class Payment extends AssignedIdEntity<UUID> {

    public enum Method { STRIPE, BANK_TRANSFER, FINANCING }

    public enum Status {
        PENDING, PROCESSING, SUCCEEDED, FAILED, CANCELLED, PARTIALLY_REFUNDED, REFUNDED;

        public boolean settled() {
            return this == SUCCEEDED || this == PARTIALLY_REFUNDED || this == REFUNDED;
        }

        public boolean open() {
            return this == PENDING || this == PROCESSING;
        }
    }

    @Id
    private UUID id;
    @Column(name = "invoice_id")
    private UUID invoiceId;
    @Column(name = "order_payment_id")
    private UUID orderPaymentId;
    @Enumerated(EnumType.STRING)
    private Method method;
    /** card | p24 | transfer (frontend {@code BuyerInvoicePayment.method}). */
    private String channel;
    private BigDecimal amount;
    private String currency = "PLN";
    @Enumerated(EnumType.STRING)
    private Status status;
    @Column(name = "bank_reference")
    private String bankReference;
    @Column(name = "stripe_payment_intent_id")
    private String stripePaymentIntentId;
    @Column(name = "registered_by")
    private UUID registeredBy;
    @Column(name = "failure_code")
    private String failureCode;
    @Column(name = "refunded_amount")
    private BigDecimal refundedAmount = Amounts.ZERO;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "booked_at")
    private Instant bookedAt;

    public BigDecimal refundable() {
        return status.settled() ? Amounts.max0(amount.subtract(refundedAmount)) : Amounts.ZERO;
    }

    public void addRefund(BigDecimal part) {
        refundedAmount = Amounts.scale(refundedAmount.add(part));
        status = refundedAmount.compareTo(amount) >= 0 ? Status.REFUNDED : Status.PARTIALLY_REFUNDED;
    }
}
