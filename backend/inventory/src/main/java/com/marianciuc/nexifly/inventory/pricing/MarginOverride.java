package com.marianciuc.nexifly.inventory.pricing;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Audited exception allowing an offer price below the 5 % margin (DLG-202; reason CLEARANCE | EXPIRING_BATCH | STRATEGIC). */
@Entity
@Table(name = "offer_margin_overrides")
@Getter
@Setter
public class MarginOverride {

    @Id
    private UUID id;
    @Column(name = "offer_id")
    private UUID offerId;
    private String reason;
    @Column(name = "valid_until")
    private LocalDate validUntil;
    private String comment = "";
    @Column(name = "net_price")
    private BigDecimal netPrice;
    @Column(name = "approved_by")
    private String approvedBy;
    @Column(name = "approved_at")
    private Instant approvedAt;

    /** Covers {@code price} when the exception is still valid and the price is not below the approved one. */
    public boolean covers(BigDecimal price, LocalDate today) {
        return !validUntil.isBefore(today) && price.compareTo(netPrice) >= 0;
    }
}
