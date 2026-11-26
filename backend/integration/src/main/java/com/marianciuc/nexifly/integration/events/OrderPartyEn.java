package com.marianciuc.nexifly.integration.events;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

/** Local read model: parties of an order, so logistics events (orderId only) can be routed to subscriptions. */
@Entity
@Table(name = "order_parties")
@Getter
@Setter
public class OrderPartyEn {

    @Id
    @Column(name = "order_id")
    private UUID orderId;
    @Column(name = "order_number")
    private String orderNumber;
    @Column(name = "buyer_company_id")
    private UUID buyerCompanyId;
    @Column(name = "seller_company_id")
    private UUID sellerCompanyId;
    @Column(name = "updated_at")
    private Instant updatedAt;
}
