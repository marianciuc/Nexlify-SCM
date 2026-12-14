package com.marianciuc.nexifly.inventory.catalog;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** event: created | manual | rule | tiers | override; source: PRICE_LIST | MARKUP_RULE | MANUAL. */
@Entity
@Table(name = "offer_price_history")
@Getter
@Setter
@NoArgsConstructor
public class OfferPriceHistory {

    @Id
    private UUID id;
    @Column(name = "offer_id")
    private UUID offerId;
    private Instant at;
    @Column(name = "net_price")
    private BigDecimal netPrice;
    private String source;
    @Column(name = "by_user")
    private String byUser;
    private String event;

    public OfferPriceHistory(UUID offerId, Instant at, BigDecimal netPrice, String source, String byUser, String event) {
        this.id = UUID.randomUUID();
        this.offerId = offerId;
        this.at = at;
        this.netPrice = netPrice;
        this.source = source;
        this.byUser = byUser;
        this.event = event;
    }
}
