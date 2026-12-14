package com.marianciuc.nexifly.inventory.product;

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

/** A company's own stock-keeping card. Its id equals the id of the company's offer for it, when one exists. */
@Entity
@Table(name = "products")
@Getter
@Setter
public class Product {

    public static final String ACTIVE = "ACTIVE";
    public static final String ARCHIVED = "ARCHIVED";

    @Id
    private UUID id;
    @Column(name = "company_id")
    private UUID companyId;
    private String sku;
    private String name;
    private String gtin;
    @Column(name = "group_name")
    private String groupName = "";
    private String brand = "";
    @Column(name = "category_id")
    private String categoryId;
    @Column(name = "base_unit")
    private String baseUnit = "szt";
    @Column(name = "vat_rate")
    private String vatRate = "23";
    @Column(name = "batch_policy")
    private String batchPolicy = "FEFO";
    @Column(name = "min_shelf_days")
    private int minShelfDays = 7;
    @Column(name = "unit_cost")
    private BigDecimal unitCost = BigDecimal.ZERO;
    /** Base sale price, net PLN per base unit; null = none. Written only by a caller who may see trade prices. */
    @Column(name = "sale_price_net")
    private BigDecimal salePriceNet;
    @Column(name = "weight_kg")
    private BigDecimal weightKg = BigDecimal.ZERO;
    @Column(name = "gross_weight_kg")
    private BigDecimal grossWeightKg = BigDecimal.ZERO;
    @Column(name = "dimensions_mm")
    private String dimensionsMm = "";
    private String status = ACTIVE;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Version
    private long version;
}
