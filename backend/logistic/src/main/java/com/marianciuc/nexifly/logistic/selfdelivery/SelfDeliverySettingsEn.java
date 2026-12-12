package com.marianciuc.nexifly.logistic.selfdelivery;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Seller's "Dostawa własna" settings (V9 {@code self_delivery_settings}), one row per carrier. */
@Entity
@Table(name = "self_delivery_settings")
@Getter
@Setter
@NoArgsConstructor
public class SelfDeliverySettingsEn {
    @Id
    @Column(name = "carrier_company_id")
    private UUID carrierCompanyId;
    @Column(nullable = false)
    private boolean enabled;
    @Column(name = "depot_code", nullable = false)
    private String depotCode = "";
    @Column(name = "radius_km", nullable = false)
    private int radiusKm = 50;
    @Column(name = "base_price_net", nullable = false)
    private BigDecimal basePriceNet = BigDecimal.ZERO.setScale(2);
    @Column(name = "price_per_km_net", nullable = false)
    private BigDecimal pricePerKmNet = BigDecimal.ZERO.setScale(2);
    @Column(name = "lead_days", nullable = false)
    private int leadDays = 1;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
    @Column(name = "updated_by")
    private String updatedBy;
    @Version
    @Column(nullable = false)
    private Long version;
}
