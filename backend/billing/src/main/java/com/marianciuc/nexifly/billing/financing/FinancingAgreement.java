package com.marianciuc.nexifly.billing.financing;

import java.math.BigDecimal;
import java.time.Instant;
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

/** Deferred payment of one order (14 or 30 days) financed by the (simulated) partner: ACTIVE → REPAID | OVERDUE → REPAID. */
@Entity
@Table(name = "financing_agreements")
@Getter
@Setter
@NoArgsConstructor
public class FinancingAgreement extends AssignedIdEntity<UUID> {

    public static final String ACTIVE = "ACTIVE";
    public static final String REPAID = "REPAID";
    public static final String OVERDUE = "OVERDUE";

    @Id
    private UUID id;
    @Column(name = "order_id")
    private UUID orderId;
    @Column(name = "order_number")
    private String orderNumber;
    @Column(name = "buyer_company_id")
    private UUID buyerCompanyId;
    @Column(name = "seller_company_id")
    private UUID sellerCompanyId;
    @Column(name = "buyer_name")
    private String buyerName = "";
    @Column(name = "seller_name")
    private String sellerName = "";
    private BigDecimal amount;
    @Column(name = "term_days")
    private int termDays;
    @Column(name = "fee_pct")
    private BigDecimal feePct;
    @Column(name = "fee_amount")
    private BigDecimal feeAmount;
    @Column(name = "seller_payout")
    private BigDecimal sellerPayout;
    private String status = ACTIVE;
    private String partner;
    @Column(name = "partner_ref")
    private String partnerRef;
    @Column(name = "idempotency_key")
    private String idempotencyKey;
    @Column(name = "created_by")
    private UUID createdBy;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "due_at")
    private Instant dueAt;
    @Column(name = "overdue_at")
    private Instant overdueAt;
    @Column(name = "repaid_at")
    private Instant repaidAt;
    @Column(name = "repay_session_id")
    private String repaySessionId;
    @Column(name = "repay_url")
    private String repayUrl;
    @Version
    private long version;

    public boolean outstanding() {
        return ACTIVE.equals(status) || OVERDUE.equals(status);
    }
}
