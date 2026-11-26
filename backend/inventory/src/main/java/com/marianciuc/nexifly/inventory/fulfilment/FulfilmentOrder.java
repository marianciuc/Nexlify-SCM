package com.marianciuc.nexifly.inventory.fulfilment;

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

/** Picking-queue projection of one paid order at one seller (SCR-316/317). */
@Entity
@Table(name = "fulfilment_orders")
@Getter
@Setter
public class FulfilmentOrder {

    /** Order machine subset of the queue + shipment READY_FOR_PLANNING; CANCELLED is internal (hidden). */
    public enum Status { PAID, IN_PROCESSING, READY_FOR_PLANNING, CANCELLED }

    @Id
    private UUID id;
    @Column(name = "order_id")
    private UUID orderId;
    @Column(name = "seller_company_id")
    private UUID sellerCompanyId;
    @Column(name = "reservation_id")
    private UUID reservationId;
    @Column(name = "order_number")
    private String orderNumber;
    @Column(name = "buyer_company_id")
    private UUID buyerCompanyId;
    @Column(name = "buyer_name")
    private String buyerName = "";
    @Column(name = "warehouse_id")
    private UUID warehouseId;
    @Column(name = "delivery_start")
    private Instant deliveryStart;
    @Column(name = "delivery_end")
    private Instant deliveryEnd;
    @Column(name = "cutoff_at")
    private Instant cutoffAt;
    @Column(name = "delivery_city")
    private String deliveryCity;
    @Enumerated(EnumType.STRING)
    private Status status;
    @Column(name = "wz_number")
    private String wzNumber;
    @Column(name = "started_at")
    private Instant startedAt;
    @Column(name = "ready_at")
    private Instant readyAt;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Version
    private long version;
}
