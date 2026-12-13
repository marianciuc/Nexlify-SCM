package com.marianciuc.nexifly.inventory.trade.sales;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.trade.sales.SalesOrderDtos.DeliveryInput;
import com.marianciuc.nexifly.inventory.trade.sales.SalesOrderDtos.DeliveryView;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.Getter;
import lombok.Setter;

/**
 * How a sales order reaches the buyer (WS-6 §5.11): picked up (default) or carried by the company's own fleet. The
 * columns live in {@code sales_orders} (V31); {@code status} follows the order and the logistics events.
 */
@Embeddable
@Getter
@Setter
public class SalesOrderDelivery {

    public static final String PICKUP = "PICKUP";
    public static final String OWN_FLEET = "OWN_FLEET";

    public static final String NONE = "NONE";
    public static final String REQUESTED = "REQUESTED";
    public static final String READY = "READY";
    public static final String PLANNED = "PLANNED";
    public static final String IN_TRANSIT = "IN_TRANSIT";
    public static final String DELIVERED = "DELIVERED";
    public static final String FAILED = "FAILED";
    public static final String CANCELLED = "CANCELLED";

    public static final Set<String> STATUSES =
            Set.of(NONE, REQUESTED, READY, PLANNED, IN_TRANSIT, DELIVERED, FAILED, CANCELLED);
    /** The shipment is still with the planner (FAILED: back in the pool for a retry): the delivery can be withdrawn. */
    public static final Set<String> WITHDRAWABLE = Set.of(REQUESTED, READY, PLANNED, FAILED);
    /** The shipment is on the road or done: the order can no longer be cancelled or switched to pickup. */
    public static final Set<String> LOCKED = Set.of(IN_TRANSIT, DELIVERED);

    public static final String ADDRESS_REQUIRED = "DELIVERY_ADDRESS_REQUIRED";
    public static final LocalTime DEFAULT_FROM = LocalTime.of(8, 0);
    public static final LocalTime DEFAULT_TO = LocalTime.of(16, 0);

    @Column(name = "delivery_mode")
    private String mode = PICKUP;
    @Column(name = "delivery_street")
    private String street;
    @Column(name = "delivery_postal_code")
    private String postalCode;
    @Column(name = "delivery_city")
    private String city;
    @Column(name = "delivery_lat")
    private Double lat;
    @Column(name = "delivery_lng")
    private Double lng;
    @Column(name = "delivery_date")
    private LocalDate date;
    @Column(name = "delivery_window_from")
    private LocalTime windowFrom = DEFAULT_FROM;
    @Column(name = "delivery_window_to")
    private LocalTime windowTo = DEFAULT_TO;
    @Column(name = "delivery_note")
    private String note;
    @Column(name = "delivery_status")
    private String status = NONE;
    @Column(name = "shipment_number")
    private String shipmentNumber;
    @Column(name = "delivered_at")
    private Instant deliveredAt;

    public boolean ownFleet() {
        return OWN_FLEET.equals(mode);
    }

    /**
     * Takes the requested delivery (absent = PICKUP); the status is not touched. Shape errors are 400; an address
     * missing for OWN_FLEET is checked at confirm ({@link #requireAddress}), not here, so a draft can be saved half-filled.
     */
    public void apply(DeliveryInput in) {
        String wanted = in == null || in.mode() == null || in.mode().isBlank() ? PICKUP
                : in.mode().trim().toUpperCase(Locale.ROOT);
        if (!PICKUP.equals(wanted) && !OWN_FLEET.equals(wanted)) {
            throw new BadRequestException("delivery.mode must be PICKUP or OWN_FLEET");
        }
        mode = wanted;
        if (PICKUP.equals(wanted)) {
            street = null;
            postalCode = null;
            city = null;
            lat = null;
            lng = null;
            date = null;
            windowFrom = DEFAULT_FROM;
            windowTo = DEFAULT_TO;
            note = null;
            return;
        }
        street = text(in.street(), 200, "street");
        postalCode = text(in.postalCode(), 20, "postalCode");
        city = text(in.city(), 100, "city");
        note = text(in.note(), 2000, "note");
        lat = range(in.lat(), 90, "lat");
        lng = range(in.lng(), 180, "lng");
        date = in.date();
        windowFrom = in.windowFrom() == null ? DEFAULT_FROM : in.windowFrom();
        windowTo = in.windowTo() == null ? DEFAULT_TO : in.windowTo();
        if (!windowFrom.isBefore(windowTo)) {
            throw new BadRequestException("delivery.windowFrom must be before delivery.windowTo");
        }
    }

    /** 422 {@code DELIVERY_ADDRESS_REQUIRED} listing every missing field (street, postalCode, city, lat, lng). */
    public void requireAddress() {
        List<FieldViolation> missing = new ArrayList<>();
        require(street, "street", missing);
        require(postalCode, "postalCode", missing);
        require(city, "city", missing);
        require(lat, "lat", missing);
        require(lng, "lng", missing);
        if (!missing.isEmpty()) {
            throw new ValidationException(ADDRESS_REQUIRED, "A delivery address with coordinates is required", missing);
        }
    }

    public DeliveryView view() {
        return new DeliveryView(mode, street, postalCode, city, lat, lng, date == null ? null : date.toString(),
                windowFrom == null ? null : windowFrom.toString(), windowTo == null ? null : windowTo.toString(), note,
                status, shipmentNumber, deliveredAt == null ? null : deliveredAt.toString());
    }

    private static void require(Object value, String field, List<FieldViolation> out) {
        if (value == null || value instanceof String s && s.isBlank()) {
            out.add(new FieldViolation("delivery." + field, ADDRESS_REQUIRED, field + " is required"));
        }
    }

    private static Double range(Double value, double max, String field) {
        if (value == null) {
            return null;
        }
        if (value.isNaN() || Math.abs(value) > max) {
            throw new BadRequestException("delivery." + field + " must be between " + -max + " and " + max);
        }
        return value;
    }

    private static String text(String raw, int max, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String t = raw.trim();
        if (t.length() > max) {
            throw new BadRequestException("delivery." + field + " is longer than " + max + " characters");
        }
        return t;
    }
}
