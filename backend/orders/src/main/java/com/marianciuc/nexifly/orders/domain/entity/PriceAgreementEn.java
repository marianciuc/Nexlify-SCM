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

/** Contract price of a buyer for a seller offer (note 08 I2: wins over the list price when active and qty ≥ minQty). */
@Entity
@Table(name = "price_agreements")
@Getter
@Setter
@NoArgsConstructor
public class PriceAgreementEn {
    @Id
    private UUID id;
    private UUID buyerCompanyId;
    private UUID sellerCompanyId;
    private String offerId;
    private BigDecimal agreedPriceNet;
    private int minQty;
    private LocalDate validFrom;
    private LocalDate validTo;
    /** ERP key of the imported row ({@code kontrahent + Indeks}, vault 24 §5.3); null for platform-created rows. */
    private String externalRef;
    private Instant createdAt;
    private Instant updatedAt;

    /** Active on {@code day}: {@code validFrom ≤ day ≤ validTo} (open-ended without {@code validTo}). */
    public boolean activeOn(LocalDate day) {
        return !validFrom.isAfter(day) && (validTo == null || !validTo.isBefore(day));
    }
}
