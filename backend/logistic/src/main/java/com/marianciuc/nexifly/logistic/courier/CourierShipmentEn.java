package com.marianciuc.nexifly.logistic.courier;

import java.math.BigDecimal;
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
import lombok.NoArgsConstructor;
import lombok.Setter;

/** One parcel handed to an external carrier by a seller (WS-7). Not a row of {@code shipments}: planning never sees it. */
@Entity
@Table(name = "courier_shipments")
@Getter
@Setter
@NoArgsConstructor
public class CourierShipmentEn {

    public enum SourceType { ORDER, SALES_ORDER, MANUAL }

    @Id
    private UUID id;
    @Column(nullable = false)
    private String number;
    @Column(name = "seller_company_id", nullable = false)
    private UUID sellerCompanyId;
    @Column(name = "buyer_company_id")
    private UUID buyerCompanyId;
    @Enumerated(EnumType.STRING)
    @Column(name = "source_type", nullable = false)
    private SourceType sourceType;
    @Column(name = "source_id")
    private UUID sourceId;
    @Column(name = "source_number")
    private String sourceNumber;
    @Column(name = "order_id")
    private UUID orderId;
    @Column(name = "shipment_id")
    private UUID shipmentId;
    @Column(nullable = false)
    private String provider;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CarrierPort.ServiceType service;
    @Column(name = "parcel_size", nullable = false)
    private String parcelSize;
    @Column(name = "weight_kg", nullable = false)
    private BigDecimal weightKg;
    @Column(name = "receiver_company")
    private String receiverCompany;
    @Column(name = "receiver_first_name", nullable = false)
    private String receiverFirstName;
    @Column(name = "receiver_last_name", nullable = false)
    private String receiverLastName;
    @Column(name = "receiver_email", nullable = false)
    private String receiverEmail;
    @Column(name = "receiver_phone", nullable = false)
    private String receiverPhone;
    @Column(name = "locker_code")
    private String lockerCode;
    @Column(name = "address_street")
    private String addressStreet;
    @Column(name = "address_building")
    private String addressBuilding;
    @Column(name = "address_city")
    private String addressCity;
    @Column(name = "address_post_code")
    private String addressPostCode;
    private String reference;
    private String comments;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CourierStatus status = CourierStatus.CREATED;
    @Column(name = "provider_status")
    private String providerStatus;
    @Column(name = "provider_shipment_id")
    private String providerShipmentId;
    @Column(name = "tracking_number")
    private String trackingNumber;
    @Column(name = "error_code")
    private String errorCode;
    @Column(name = "poll_attempts", nullable = false)
    private int pollAttempts;
    @Column(name = "next_poll_at")
    private Instant nextPollAt;
    @Column(name = "label_issued_at")
    private Instant labelIssuedAt;
    @Column(name = "delivered_at")
    private Instant deliveredAt;
    @Column(name = "created_by")
    private String createdBy;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
    @Version
    private Long version;

    public int weightGrams() {
        return weightKg.movePointRight(3).intValueExact();
    }
}
