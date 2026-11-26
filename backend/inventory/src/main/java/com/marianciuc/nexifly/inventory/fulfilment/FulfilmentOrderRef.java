package com.marianciuc.nexifly.inventory.fulfilment;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Order metadata captured from order-events (number, buyer, delivery window, city). */
@Entity
@Table(name = "fulfilment_order_refs")
@Getter
@Setter
public class FulfilmentOrderRef {

    @Id
    @Column(name = "order_id")
    private UUID orderId;
    @Column(name = "order_number")
    private String orderNumber;
    @Column(name = "buyer_company_id")
    private UUID buyerCompanyId;
    @Column(name = "buyer_name")
    private String buyerName;
    @Column(name = "delivery_start")
    private Instant deliveryStart;
    @Column(name = "delivery_end")
    private Instant deliveryEnd;
    @Column(name = "delivery_city")
    private String deliveryCity;
    private boolean cancelled;
    @Column(name = "updated_at")
    private Instant updatedAt;
}
