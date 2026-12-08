package com.marianciuc.nexifly.logistic.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.common.LogisticsErrors;
import com.marianciuc.nexifly.logistic.domain.Enums.Risk;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import static com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus.*;

/** Shipment = one pickup warehouse of one order (vault 10 §3 machine `shipment`). */
@Entity
@Table(name = "shipments")
@Getter
@Setter
@NoArgsConstructor
public class ShipmentEn {

    /** Allowed transitions (vault 10 §3). */
    private static final Map<ShipmentStatus, Set<ShipmentStatus>> TRANSITIONS = Map.of(
            AWAITING_READINESS, EnumSet.of(READY_FOR_PLANNING, CANCELLED),
            READY_FOR_PLANNING, EnumSet.of(PLANNED, CANCELLED),
            PLANNED, EnumSet.of(READY_FOR_PLANNING, PICKED_UP, DELIVERY_FAILED, CANCELLED),
            PICKED_UP, EnumSet.of(DELIVERED, DELIVERY_FAILED),
            DELIVERY_FAILED, EnumSet.of(READY_FOR_PLANNING),
            DELIVERED, EnumSet.noneOf(ShipmentStatus.class),
            CANCELLED, EnumSet.noneOf(ShipmentStatus.class));

    @Id
    private UUID id;
    @Column(nullable = false)
    private String number;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ShipmentKind kind = ShipmentKind.ORDER;
    @Column(name = "order_id")
    private UUID orderId;
    @Column(name = "order_number")
    private String orderNumber;
    @Column(name = "sales_order_id")
    private UUID salesOrderId;
    @Column(name = "sales_order_number")
    private String salesOrderNumber;
    @Column(name = "seller_company_id")
    private UUID sellerCompanyId;
    @Column(name = "buyer_company_id")
    private UUID buyerCompanyId;
    @Column(name = "carrier_company_id", nullable = false)
    private UUID carrierCompanyId;
    @Column(name = "warehouse_id")
    private UUID warehouseId;
    @Column(name = "sender_name", nullable = false)
    private String senderName;
    @Column(name = "receiver_name", nullable = false)
    private String receiverName;
    @Column(name = "pickup_address", nullable = false)
    private String pickupAddress = "";
    @Column(name = "pickup_lat")
    private double pickupLat;
    @Column(name = "pickup_lng")
    private double pickupLng;
    @Column(name = "dropoff_location_id")
    private UUID dropoffLocationId;
    @Column(name = "dropoff_address", nullable = false)
    private String dropoffAddress = "";
    @Column(name = "dropoff_city", nullable = false)
    private String dropoffCity = "";
    @Column(name = "dropoff_lat")
    private double dropoffLat;
    @Column(name = "dropoff_lng")
    private double dropoffLng;
    @Column(name = "window_from", nullable = false)
    private Instant windowFrom;
    @Column(name = "window_to", nullable = false)
    private Instant windowTo;
    @Column(name = "pool_date", nullable = false)
    private LocalDate poolDate;
    @Column(name = "weight_kg")
    private double weightKg;
    @Column(name = "volume_m3")
    private double volumeM3;
    /** Floor pallet places × 10 (jsprit dimension 1, vault 21 §4.3). */
    @Column(name = "floor_units")
    private int floorUnits;
    private double ldm;
    @Column(name = "hu_count")
    private int huCount;
    @Column(name = "max_hu_length_mm")
    private int maxHuLengthMm;
    @Column(name = "max_hu_height_mm")
    private int maxHuHeightMm;
    @Column(nullable = false)
    private String lines = "[]";
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ShipmentStatus status = AWAITING_READINESS;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Risk risk = Risk.LOW;
    @Column(name = "risk_cause")
    private String riskCause;
    @Column(name = "notified_at")
    private Instant notifiedAt;
    @Column(name = "carry_over")
    private int carryOver;
    private int attempts;
    @Column(name = "quote_id")
    private UUID quoteId;
    @Column(name = "delivery_price_net")
    private BigDecimal deliveryPriceNet;
    @Column(name = "solo_cost")
    private BigDecimal soloCost;
    @Column(name = "allocated_cost")
    private BigDecimal allocatedCost;
    @Column(name = "transfer_price")
    private BigDecimal transferPrice;
    @Column(name = "trip_id")
    private UUID tripId;
    @Column(name = "planning_run_id")
    private Long planningRunId;
    @Column(name = "pickup_eta")
    private Instant pickupEta;
    @Column(name = "delivery_eta")
    private Instant deliveryEta;
    @Column(name = "picked_up_at")
    private Instant pickedUpAt;
    @Column(name = "delivered_at")
    private Instant deliveredAt;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();
    @Version
    private Long version;

    public static boolean canTransition(ShipmentStatus from, ShipmentStatus to) {
        return TRANSITIONS.getOrDefault(from, Set.of()).contains(to);
    }

    /** Applies a FSM transition; 409 {@code SHIPMENT_INVALID_TRANSITION} otherwise. */
    public void transitionTo(ShipmentStatus next, Instant now) {
        if (!canTransition(status, next)) {
            throw LogisticsErrors.conflict("SHIPMENT_INVALID_TRANSITION", number + ": " + status + " → " + next);
        }
        status = next;
        updatedAt = now;
    }

    /** `DST/2026/11/0087` → `DST/0087` (dock board reference). */
    public String shortRef() {
        String[] parts = number.split("/");
        return parts.length >= 4 ? parts[0] + "/" + parts[3] : number;
    }
}
