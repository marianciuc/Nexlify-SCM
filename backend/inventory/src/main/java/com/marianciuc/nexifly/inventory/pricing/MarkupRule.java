package com.marianciuc.nexifly.inventory.pricing;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

/** Seller markup rule (SCR-205): scope category | product | all, rounding step, minimum margin. */
@Entity
@Table(name = "markup_rules")
@Getter
@Setter
public class MarkupRule implements PricingMath.Rule {

    @Id
    private UUID id;
    @Column(name = "seller_company_id")
    private UUID sellerCompanyId;
    private String scope;
    private String target;
    @Column(name = "markup_pct")
    private BigDecimal markupPct;
    @Column(name = "min_margin_pct")
    private BigDecimal minMarginPct;
    private String rounding;
    @Column(name = "example_cost")
    private BigDecimal exampleCost = BigDecimal.ZERO;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Version
    private long version;

    @Override
    public String scope() {
        return scope;
    }

    @Override
    public String target() {
        return target;
    }
}
