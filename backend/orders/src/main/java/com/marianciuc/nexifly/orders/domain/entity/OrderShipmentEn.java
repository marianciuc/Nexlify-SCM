package com.marianciuc.nexifly.orders.domain.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Shipment projection from logistics-events (note 08 §9 {@code order_shipments}). */
@Entity
@Table(name = "order_shipments")
@Getter
@Setter
@NoArgsConstructor
public class OrderShipmentEn {
    public static final String CREATED = "CREATED";
    public static final String PLANNED = "PLANNED";
    public static final String PICKED_UP = "PICKED_UP";
    public static final String DELIVERED = "DELIVERED";
    public static final String FAILED = "FAILED";
    public static final String CANCELLED = "CANCELLED";

    @Id
    private UUID shipmentId;
    private UUID orderId;
    private String shipmentNumber;
    private String warehouseId;
    private String status;
    private UUID tripId;
    private String tripNumber;
    private String driverName;
    private Instant pickupEta;
    private Instant deliveryEta;
    private Instant pickedUpAt;
    private Instant deliveredAt;
    private Boolean inFull;
    private Boolean withinWindow;
    private String receivedBy;
    private String podId;
}
