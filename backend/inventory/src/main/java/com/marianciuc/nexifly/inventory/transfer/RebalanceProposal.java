package com.marianciuc.nexifly.inventory.transfer;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

/** Proactive rebalancing proposal donor → recipient (vault 39 §4). Snapshot of covers at proposal time. */
@Entity
@Table(name = "rebalance_proposals")
@Getter
@Setter
public class RebalanceProposal {

    public enum Status { PROPOSED, ACCEPTED, REJECTED, EXPIRED }

    @Id
    private UUID id;
    @Column(name = "owner_company_id")
    private UUID ownerCompanyId;
    @Column(name = "offer_id")
    private UUID offerId;
    @Column(name = "product_name")
    private String productName;
    @Column(name = "from_warehouse_id")
    private UUID fromWarehouseId;
    @Column(name = "to_warehouse_id")
    private UUID toWarehouseId;
    private int qty;
    @Column(name = "cover_from")
    private BigDecimal coverFrom;
    @Column(name = "cover_to")
    private BigDecimal coverTo;
    @Column(name = "on_hand_from")
    private Integer onHandFrom;
    @Column(name = "on_hand_to")
    private Integer onHandTo;
    @Column(name = "cover_after")
    private BigDecimal coverAfter;
    @Column(name = "benefit_net")
    private BigDecimal benefitNet;
    @Column(name = "transfer_price_net")
    private BigDecimal transferPriceNet;
    @Column(name = "valid_until")
    private Instant validUntil;
    @Enumerated(EnumType.STRING)
    private Status status = Status.PROPOSED;
    @Column(name = "reject_reason")
    private String rejectReason;
    @Column(name = "reject_comment")
    private String rejectComment;
    @Column(name = "suppressed_until")
    private Instant suppressedUntil;
    @Column(name = "transfer_id")
    private UUID transferId;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "decided_at")
    private Instant decidedAt;
    @Column(name = "decided_by")
    private String decidedBy;
    @Version
    private long version;
}
