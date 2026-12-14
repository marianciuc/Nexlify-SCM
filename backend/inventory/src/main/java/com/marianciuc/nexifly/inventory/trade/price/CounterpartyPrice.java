package com.marianciuc.nexifly.inventory.trade.price;

import java.math.BigDecimal;
import java.time.LocalDate;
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

/** An individual price of one counterparty for one product, per base unit, optionally limited in time. */
@Entity
@Table(name = "counterparty_prices")
@Getter
@Setter
public class CounterpartyPrice implements Persistable<UUID> {

    @Id
    private UUID id;
    @Column(name = "counterparty_id")
    private UUID counterpartyId;
    @Column(name = "product_id")
    private UUID productId;
    @Column(name = "min_qty")
    private int minQty = 1;
    @Column(name = "net_price")
    private BigDecimal netPrice;
    @Column(name = "valid_from")
    private LocalDate validFrom;
    @Column(name = "valid_to")
    private LocalDate validTo;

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
