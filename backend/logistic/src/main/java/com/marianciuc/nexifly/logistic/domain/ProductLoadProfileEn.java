package com.marianciuc.nexifly.logistic.domain;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Copy of the product packaging profile (vault 21 §4.1), JSON array of {@code PackagingLevel}. */
@Entity
@Table(name = "product_load_profiles")
@Getter
@Setter
@NoArgsConstructor
public class ProductLoadProfileEn {
    @Id
    @Column(name = "product_id")
    private UUID productId;
    @Column(name = "seller_company_id")
    private UUID sellerCompanyId;
    @Column(nullable = false)
    private String packaging;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();
}
