package com.marianciuc.nexifly.logistic.courier.web;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.courier.CarrierPort.ServiceType;
import com.marianciuc.nexifly.logistic.courier.CourierShipmentEn;
import com.marianciuc.nexifly.logistic.courier.CourierShipmentEn.SourceType;
import com.marianciuc.nexifly.logistic.courier.CourierStatus;
import com.marianciuc.nexifly.logistic.courier.CourierService.TimelineEntry;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Request and response bodies of the courier API (WS-7 spec §6). Every free text is bounded and free of control characters. */
public final class CourierDtos {

    private static final String TEXT = "^[^\\p{Cntrl}]*$";

    private CourierDtos() {
    }

    public record ReceiverInput(
            @Size(max = 100) @Pattern(regexp = TEXT) String companyName,
            @NotBlank @Size(max = 60) @Pattern(regexp = TEXT) String firstName,
            @NotBlank @Size(max = 60) @Pattern(regexp = TEXT) String lastName,
            @NotBlank @Email @Size(max = 120) @Pattern(regexp = TEXT) String email,
            @NotBlank @Size(max = 20) @Pattern(regexp = "^(\\+?48)?[0-9 -]{9,13}$") String phone) {
    }

    public record AddressInput(
            @NotBlank @Size(max = 120) @Pattern(regexp = TEXT) String street,
            @NotBlank @Size(max = 20) @Pattern(regexp = "^[0-9A-Za-z/\\- ]{1,20}$") String buildingNumber,
            @NotBlank @Size(max = 80) @Pattern(regexp = TEXT) String city,
            @NotBlank @Pattern(regexp = "^[0-9]{2}-[0-9]{3}$") String postCode) {
    }

    /**
     * {@code shipmentId} for ORDER, {@code salesOrderId} (+ optional {@code sourceNumber}) for SALES_ORDER; weight in grams
     * (100 to 25 000, a whole number: no unbounded decimal parsing).
     */
    public record CreateRequest(
            @NotNull SourceType sourceType,
            UUID shipmentId,
            UUID salesOrderId,
            @Size(max = 64) @Pattern(regexp = TEXT) String sourceNumber,
            @NotNull ServiceType service,
            @NotNull @Pattern(regexp = "^[ABC]$") String parcelSize,
            @NotNull @Min(100) @Max(25_000) Integer weightGrams,
            @NotNull @Valid ReceiverInput receiver,
            @Pattern(regexp = "^[A-Z0-9]{3,16}$") String lockerCode,
            @Valid AddressInput address,
            @Size(max = 100) @Pattern(regexp = TEXT) String reference,
            @Size(max = 200) @Pattern(regexp = TEXT) String comments) {
    }

    public record SimulateRequest(@NotNull CourierStatus status) {
    }

    public record ConfigView(String provider, boolean live, boolean simulation, BigDecimal pricePerLabel, String currency,
                             List<String> services, List<String> parcelSizes) {
    }

    public record TimelineView(Instant at, CourierStatus status, String providerStatus, String note) {
        static TimelineView of(TimelineEntry e) {
            return new TimelineView(e.at(), e.status(), e.providerStatus(), e.note());
        }
    }

    /** Seller's view. */
    public record CourierView(
            UUID id, String number, SourceType sourceType, UUID sourceId, String sourceNumber, UUID orderId, UUID shipmentId,
            String provider, ServiceType service, String parcelSize, BigDecimal weightKg, String receiverName,
            String receiverCompany, String receiverEmail, String receiverPhone, String lockerCode, String address,
            String reference, String comments, CourierStatus status, String providerStatus, String trackingNumber,
            String trackingUrl, String errorCode, boolean labelAvailable, Instant labelIssuedAt, Instant deliveredAt,
            Instant createdAt, Instant updatedAt, List<TimelineView> timeline) {

        static CourierView of(CourierShipmentEn c, List<TimelineEntry> timeline) {
            return new CourierView(c.getId(), c.getNumber(), c.getSourceType(), c.getSourceId(), c.getSourceNumber(),
                    c.getOrderId(), c.getShipmentId(), c.getProvider(), c.getService(), c.getParcelSize(), c.getWeightKg(),
                    c.getReceiverFirstName() + " " + c.getReceiverLastName(), c.getReceiverCompany(), c.getReceiverEmail(),
                    c.getReceiverPhone(), c.getLockerCode(), addressOf(c), c.getReference(), c.getComments(), c.getStatus(),
                    c.getProviderStatus(), c.getTrackingNumber(), trackingUrlOf(c), c.getErrorCode(),
                    c.getStatus() != CourierStatus.CREATED && c.getStatus() != CourierStatus.CANCELLED
                            && c.getStatus() != CourierStatus.FAILED,
                    c.getLabelIssuedAt(), c.getDeliveredAt(), c.getCreatedAt(), c.getUpdatedAt(),
                    timeline == null ? null : timeline.stream().map(TimelineView::of).toList());
        }
    }

    /** Buyer's view of the parcels of an order: no receiver data, no label, no seller references. */
    public record OrderParcelView(UUID id, String number, ServiceType service, CourierStatus status, String trackingNumber,
                                  String trackingUrl, Instant deliveredAt, Instant updatedAt, List<TimelineView> timeline) {

        static OrderParcelView of(CourierShipmentEn c, List<TimelineEntry> timeline) {
            return new OrderParcelView(c.getId(), c.getNumber(), c.getService(), c.getStatus(), c.getTrackingNumber(),
                    trackingUrlOf(c), c.getDeliveredAt(), c.getUpdatedAt(), timeline.stream().map(TimelineView::of).toList());
        }
    }

    private static String addressOf(CourierShipmentEn c) {
        return c.getAddressStreet() == null ? null : c.getAddressStreet() + " " + c.getAddressBuilding() + ", "
                + c.getAddressPostCode() + " " + c.getAddressCity();
    }

    private static String trackingUrlOf(CourierShipmentEn c) {
        return "INPOST".equals(c.getProvider()) && c.getTrackingNumber() != null
                ? "https://inpost.pl/sledzenie-przesylek?number=" + c.getTrackingNumber() : null;
    }
}
