package com.marianciuc.nexifly.inventory.trade.price;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

/** A named price list of a company's direct sales; its tiers are {@link TradePriceListItem}s. */
@Entity
@Table(name = "trade_price_lists")
@Getter
@Setter
public class TradePriceList {

    @Id
    private UUID id;
    @Column(name = "company_id")
    private UUID companyId;
    private String name;
    @Column(name = "valid_from")
    private LocalDate validFrom;
    @Column(name = "valid_to")
    private LocalDate validTo;
    private boolean active = true;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Version
    private long version;
}
