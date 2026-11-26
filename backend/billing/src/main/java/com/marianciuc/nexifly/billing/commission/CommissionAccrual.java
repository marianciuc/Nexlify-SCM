package com.marianciuc.nexifly.billing.commission;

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

/** Commission earned on a completed order (ACCRUAL) or given back by a GOODS correction (CORRECTION, negative). */
@Entity
@Table(name = "commission_accruals")
@Getter
@Setter
@NoArgsConstructor
public class CommissionAccrual extends AssignedIdEntity<UUID> {

    public static final String ACCRUAL = "ACCRUAL";
    public static final String CORRECTION = "CORRECTION";

    @Id
    private UUID id;
    @Column(name = "order_id")
    private UUID orderId;
    @Column(name = "order_number")
    private String orderNumber;
    @Column(name = "seller_company_id")
    private UUID sellerCompanyId;
    @Column(name = "seller_name")
    private String sellerName;
    private String kind;
    @Column(name = "source_ref")
    private String sourceRef;
    @Column(name = "order_net")
    private BigDecimal orderNet;
    private BigDecimal rate;
    private BigDecimal commission;
    private String period;
    @Column(name = "accrued_at")
    private Instant accruedAt;
    @Column(name = "invoice_id")
    private UUID invoiceId;
}
