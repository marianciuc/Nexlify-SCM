package com.marianciuc.nexifly.billing.connect;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.AssignedIdEntity;
import com.marianciuc.nexifly.billing.common.Amounts;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Money owed to a seller for one settled payment: a provider Transfer ({@code TRANSFER}) or a payout made by the
 * financing partner ({@code FINANCING}). {@code amount} is net of the platform commission (and of the partner fee).
 */
@Entity
@Table(name = "seller_transfers")
@Getter
@Setter
@NoArgsConstructor
public class SellerTransfer extends AssignedIdEntity<UUID> {

    public static final String TRANSFER = "TRANSFER";
    public static final String FINANCING = "FINANCING";
    public static final String PENDING = "PENDING";
    public static final String PAID = "PAID";
    public static final String FAILED = "FAILED";

    @Id
    private UUID id;
    @Column(name = "seller_company_id")
    private UUID sellerCompanyId;
    private String kind;
    @Column(name = "order_id")
    private UUID orderId;
    @Column(name = "order_number")
    private String orderNumber;
    @Column(name = "invoice_id")
    private UUID invoiceId;
    @Column(name = "payment_id")
    private UUID paymentId;
    @Column(name = "payment_intent_id")
    private String paymentIntentId;
    @Column(name = "agreement_id")
    private UUID agreementId;
    private String gateway;
    private BigDecimal amount;
    private BigDecimal commission = Amounts.ZERO;
    @Column(name = "partner_fee")
    private BigDecimal partnerFee = Amounts.ZERO;
    @Column(name = "reversed_amount")
    private BigDecimal reversedAmount = Amounts.ZERO;
    @Column(name = "reverse_pending")
    private BigDecimal reversePending = Amounts.ZERO;
    private String currency = "PLN";
    private String status = PENDING;
    @Column(name = "transfer_group")
    private String transferGroup;
    @Column(name = "provider_transfer_id")
    private String providerTransferId;
    @Column(name = "destination_account")
    private String destinationAccount;
    @Column(name = "failure_code")
    private String failureCode;
    private int attempts;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "transferred_at")
    private Instant transferredAt;
    @Version
    private long version;

    /** What the seller really keeps: the amount minus what was reversed (refunds). */
    public BigDecimal net() {
        return Amounts.max0(amount.subtract(reversedAmount));
    }

    /** Part of the amount a refund can still claim back (neither reversed nor already queued for reversal). */
    public BigDecimal reversible() {
        return Amounts.max0(amount.subtract(reversedAmount).subtract(reversePending));
    }
}
