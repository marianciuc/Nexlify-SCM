package com.marianciuc.nexifly.logistic.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Checkout delivery quote (vault 21 §7), valid 30 min. */
@Entity
@Table(name = "delivery_quotes")
@Getter
@Setter
@NoArgsConstructor
public class DeliveryQuoteEn {
    @Id
    private UUID id;
    @Column(name = "seller_company_id")
    private UUID sellerCompanyId;
    @Column(name = "vehicle_type_code", nullable = false)
    private String vehicleTypeCode;
    @Column(name = "depot_code", nullable = false)
    private String depotCode;
    private double km;
    private int minutes;
    @Column(name = "solo_cost", nullable = false)
    private BigDecimal soloCost;
    @Column(name = "price_net", nullable = false)
    private BigDecimal priceNet;
    @Column(nullable = false)
    private String breakdown;
    @Column(name = "valid_until", nullable = false)
    private Instant validUntil;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
}
