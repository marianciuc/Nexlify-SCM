package com.marianciuc.nexifly.orders.domain.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.orders.domain.OrderFsm;
import com.marianciuc.nexifly.orders.domain.OrderStatus;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Order aggregate (vault note 08 §2). One buyer, one seller (I1). The status changes only through the explicit
 * transition methods, each of which checks {@link OrderFsm} (409 {@code ORDER_INVALID_TRANSITION}) and appends a
 * history row (I4).
 */
@Entity
@Table(name = "orders")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OrderEn {

    @Id
    private UUID id;
    @Column(name = "order_number", nullable = false, unique = true)
    private String orderNumber;
    private UUID checkoutGroupId;
    private UUID buyerCompanyId;
    private UUID sellerCompanyId;
    private UUID createdByUserId;
    private String placedBy;
    private String source;
    @Enumerated(EnumType.STRING)
    @Setter(AccessLevel.NONE)
    private OrderStatus status;
    private String currency;

    private BigDecimal goodsNet;
    @Column(name = "vat_amount")
    private BigDecimal vatAmount;
    private BigDecimal deliveryPriceNet;
    private BigDecimal totalGross;
    private BigDecimal paidGross;
    private BigDecimal commissionNet;

    private String deliveryLocationId;
    private String locationName;
    private String locationAddress;
    private String locationCity;
    private boolean locationHasGeo;
    private Double locationLat;
    private Double locationLon;
    private Instant deliveryWindowFrom;
    private Instant deliveryWindowTo;
    private String deliveryQuoteId;
    private String quoteSource;
    /** WS-6 §5.13: copied from the checkout quote; {@code SELLER} = the seller's own fleet carries the order. */
    private String deliveryMode = DeliveryModes.PLATFORM;

    private String sellerName;
    private String sellerCity;
    private String sellerNip;
    private int sellerScore;
    private String buyerName;
    private String buyerLegalName;
    private String buyerNip;
    private String buyerAddress;

    private UUID reservationId;
    private short paymentWindowHours;
    private Instant paymentDueAt;
    private String riskTier;
    private boolean riskReview;
    private String cancelReason;
    private String cancelMessage;
    private String cancelledBy;
    private Instant cancelledAt;
    private String paymentFailure;
    private Instant placedAt;
    private Instant deliveredAt;
    private Instant completedAt;
    private Boolean inFull;
    private Boolean onTime;
    private UUID rfqAwardId;
    private UUID rfqId;
    private String rfqNumber;
    /** ERP order number of an imported order (source IMPORT); unique per buyer. */
    private String externalRef;
    /** Comma-separated import review flags ({@code PRICE_MISMATCH}, {@code REVIEW}); null outside imports. */
    private String importFlags;
    /** JSON {@code [{warehouseId, offerId, qty}]}: chosen sourcing option, sent as ReserveStock.preferredAllocation. */
    private String preferredAllocation;

    @Version
    private long version;
    private Instant createdAt;
    private Instant updatedAt;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("lineNo ASC")
    private List<OrderLineEn> lines = new ArrayList<>();

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("changedAt ASC")
    private List<OrderStatusHistoryEn> history = new ArrayList<>();

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<OrderAllocationEn> allocations = new ArrayList<>();

    /** Transition record handed to the event publisher. */
    public record StatusChange(OrderStatus from, OrderStatus to, String changedBy, String reason) {
    }

    public static OrderEn create(UUID id, String orderNumber, OrderStatus initial, Instant at, String changedBy,
                                 String note) {
        if (!OrderFsm.INITIAL.contains(initial)) {
            throw new IllegalArgumentException("Order cannot be created in " + initial);
        }
        OrderEn o = new OrderEn();
        o.id = id;
        o.orderNumber = orderNumber;
        o.status = initial;
        o.currency = "PLN";
        o.paidGross = BigDecimal.ZERO.setScale(2);
        o.commissionNet = BigDecimal.ZERO.setScale(2);
        o.placedAt = at;
        o.createdAt = at;
        o.updatedAt = at;
        o.source = "CHECKOUT";
        o.history.add(OrderStatusHistoryEn.of(o, null, initial, changedBy, note, null, at));
        return o;
    }

    public void addLine(OrderLineEn line) {
        line.setOrder(this);
        lines.add(line);
    }

    public void addAllocation(OrderAllocationEn allocation) {
        allocation.setOrder(this);
        allocations.add(allocation);
    }

    // ------------------------------------------------------------------ explicit transitions (note 08 §3)

    /** T3: DRAFT → SUBMITTED (risk review approved). */
    public StatusChange submit(Instant at, String by, String note) {
        riskReview = false;
        return move(OrderStatus.SUBMITTED, at, by, note, null);
    }

    /** T4: SUBMITTED → RESERVED on {@code StockReserved}. */
    public StatusChange markReserved(UUID reservation, Instant at) {
        StatusChange change = move(OrderStatus.RESERVED, at, "SYSTEM", "Rezerwacja magazynowa", null);
        reservationId = reservation;
        return change;
    }

    /** T5: SUBMITTED → CANCELLED_OUT_OF_STOCK on {@code StockReservationFailed}. */
    public StatusChange cancelOutOfStock(Instant at, String detail) {
        StatusChange change = move(OrderStatus.CANCELLED_OUT_OF_STOCK, at, "SYSTEM", "Brak towaru", "OUT_OF_STOCK");
        cancelReason = "OUT_OF_STOCK";
        cancelMessage = detail;
        cancelledBy = "SYSTEM";
        cancelledAt = at;
        return change;
    }

    /** T6: RESERVED → AWAITING_PAYMENT when every expected invoice was issued. */
    public StatusChange markAwaitingPayment(Instant at, Instant dueAt) {
        StatusChange change = move(OrderStatus.AWAITING_PAYMENT, at, "SYSTEM", sellerName, null);
        paymentDueAt = dueAt;
        return change;
    }

    /** T7: AWAITING_PAYMENT → PAID on {@code OrderPaymentCompleted}. */
    public StatusChange markPaid(Instant at, BigDecimal paidTotal, String note) {
        StatusChange change = move(OrderStatus.PAID, at, "SYSTEM", note, null);
        paidGross = paidTotal.min(totalGross);
        paymentFailure = null;
        return change;
    }

    /** T8: AWAITING_PAYMENT → PAYMENT_FAILED. */
    public StatusChange markPaymentFailed(Instant at, String failure) {
        StatusChange change = move(OrderStatus.PAYMENT_FAILED, at, "SYSTEM", "Płatność odrzucona", failure);
        paymentFailure = failure;
        return change;
    }

    /** T8b: PAYMENT_FAILED → AWAITING_PAYMENT on the next payment. */
    public StatusChange resumeAwaitingPayment(Instant at) {
        return move(OrderStatus.AWAITING_PAYMENT, at, "SYSTEM", "Ponowna płatność", null);
    }

    /** T9: PAID → IN_PROCESSING (automatic after T7). */
    public StatusChange startProcessing(Instant at) {
        return move(OrderStatus.IN_PROCESSING, at, "SYSTEM", sellerName, null);
    }

    /** T10: IN_PROCESSING → SHIPPED when the last shipment was picked up. */
    public StatusChange markShipped(Instant at, String note) {
        return move(OrderStatus.SHIPPED, at, "SYSTEM", note, null);
    }

    /** T11: SHIPPED → DELIVERED when the last shipment was delivered. */
    public StatusChange markDelivered(Instant at, boolean allInFull, boolean allOnTime, String note) {
        StatusChange change = move(OrderStatus.DELIVERED, at, "SYSTEM", note, null);
        deliveredAt = at;
        inFull = allInFull;
        onTime = allOnTime;
        return change;
    }

    /** T12 / T14: DELIVERED or DISPUTED → COMPLETED. */
    public StatusChange complete(Instant at, String by, String note) {
        StatusChange change = move(OrderStatus.COMPLETED, at, by, note, null);
        completedAt = at;
        return change;
    }

    /** T13 / T13a: DELIVERED or SHIPPED → DISPUTED. */
    public StatusChange markDisputed(Instant at, String by, String note, String reason) {
        return move(OrderStatus.DISPUTED, at, by, note, reason);
    }

    /** T15, T16, T17: → CANCELLED. */
    public StatusChange cancel(Instant at, String by, String actor, String reason, String message, String note) {
        StatusChange change = move(OrderStatus.CANCELLED, at, by, note, reason);
        cancelReason = reason;
        cancelMessage = message;
        cancelledBy = actor;
        cancelledAt = at;
        riskReview = false;
        return change;
    }

    private StatusChange move(OrderStatus to, Instant at, String by, String note, String reason) {
        OrderFsm.check(status, to);
        OrderStatus from = status;
        status = to;
        updatedAt = at;
        history.add(OrderStatusHistoryEn.of(this, from, to, by, note == null ? "" : note, reason, at));
        return new StatusChange(from, to, by, reason);
    }

    public BigDecimal unpaidGross() {
        return totalGross.subtract(paidGross);
    }
}
