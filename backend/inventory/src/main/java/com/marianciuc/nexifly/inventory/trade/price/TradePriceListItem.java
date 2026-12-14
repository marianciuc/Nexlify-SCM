package com.marianciuc.nexifly.inventory.trade.price;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.domain.Persistable;

/** One quantity tier of a product in a price list: from {@code minQty} base units the unit costs {@code netPrice}. */
@Entity
@Table(name = "trade_price_list_items")
@Getter
@Setter
public class TradePriceListItem implements Persistable<UUID> {

    @Id
    private UUID id;
    @Column(name = "price_list_id")
    private UUID priceListId;
    @Column(name = "product_id")
    private UUID productId;
    @Column(name = "min_qty")
    private int minQty = 1;
    @Column(name = "net_price")
    private BigDecimal netPrice;

    @Transient
    private boolean fresh = true;

    @Override
    public boolean isNew() {
        return fresh;
    }

    @PostLoad
    @PostPersist
    void stored() {
        fresh = false;
    }
}
