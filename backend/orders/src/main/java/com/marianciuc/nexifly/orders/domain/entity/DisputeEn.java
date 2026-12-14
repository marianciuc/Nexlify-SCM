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

/** One dispute per order (flow 42, note 08 §6). */
@Entity
@Table(name = "disputes")
@Getter
@Setter
@NoArgsConstructor
public class DisputeEn {
    public static final String OPEN = "OPEN";
    public static final String UNDER_REVIEW = "UNDER_REVIEW";

    @Id
    private UUID id;
    private String number;
    private UUID orderId;
    /** BUYER | SYSTEM */
    private String openedBy;
    /** shortage | damage | mismatch | other | UNDELIVERABLE | CANCELLED_IN_TRANSIT */
    private String reason;
    private String offerId;
    private int quantity;
    private String description;
    private BigDecimal claimGross;
    private int photos;
    private String status;
    private String assignee;
    /** credit | reship | reject */
    private String sellerPosition;
    private String sellerComment;
    private int sellerAttachments;
    private Instant sellerRespondedAt;
    /** ACCEPT | CREDIT | REFUND */
    private String decision;
    private BigDecimal decidedAmountGross;
    private String justification;
    private String decidedBy;
    private String creditNoteNumber;
    private Instant openedAt;
    private Instant updatedAt;
    private Instant resolvedAt;

    public boolean isOpen() {
        return OPEN.equals(status) || UNDER_REVIEW.equals(status);
    }
}
