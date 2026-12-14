package com.marianciuc.nexifly.orders.domain.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Manual risk review of a DRAFT order held by RiskPolicy (note 36 §4). */
@Entity
@Table(name = "risk_reviews")
@Getter
@Setter
@NoArgsConstructor
public class RiskReviewEn {
    public static final String PENDING = "PENDING";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";

    @Id
    private UUID id;
    private UUID orderId;
    /** Comma separated rule codes (R1..R8). */
    private String rules;
    private String buyerTier;
    private int buyerScore;
    private BigDecimal amountGross;
    private Instant heldAt;
    private String status;
    private Instant decidedAt;
    private String decidedBy;
    private String approveCondition;
    private String rejectReason;
    private String comment;
}
