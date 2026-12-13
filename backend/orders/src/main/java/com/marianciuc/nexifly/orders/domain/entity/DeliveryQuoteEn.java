package com.marianciuc.nexifly.orders.domain.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Delivery quote shown at checkout (valid 30 min, note 08 §4). */
@Entity
@Table(name = "delivery_quotes")
@Getter
@Setter
@NoArgsConstructor
public class DeliveryQuoteEn {
    @Id
    private UUID id;
    private UUID buyerCompanyId;
    private UUID sellerCompanyId;
    private String locationId;
    private BigDecimal priceNet;
    private BigDecimal soloCostNet;
    private String vehicle;
    private boolean fallback;
    private LocalDate earliestDate;
    private Instant validUntil;
    /** Buyer's desired delivery date the quote was ranked for (vault 39 §2.1), nullable. */
    private LocalDate requiredBy;
    /** JSON {@code [{warehouseId, offerId, qty}]} of the chosen sourcing option; null without sourcing. */
    private String preferredAllocation;
    /** JSON of the ranked {@code Views.SourcingOption}s shown in the quote; null without sourcing. */
    private String sourcingOptions;
    /** WS-6 §5.13: {@code PLATFORM} (default) or {@code SELLER} ("Dostawa własna", cart-group quotes only). */
    private String deliveryMode = DeliveryModes.PLATFORM;
    /** The seller when {@code deliveryMode = SELLER}; null for the platform fleet. */
    private UUID carrierCompanyId;
    private Instant createdAt;
}
