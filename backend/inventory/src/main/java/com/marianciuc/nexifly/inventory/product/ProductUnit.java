package com.marianciuc.nexifly.inventory.product;

import java.io.Serializable;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** An additional unit of a product: one such unit holds {@code factor} base units. */
@Entity
@Table(name = "product_units")
@IdClass(ProductUnit.Key.class)
@Getter
@Setter
@NoArgsConstructor
public class ProductUnit {

    @Id
    @Column(name = "product_id")
    private UUID productId;
    @Id
    @Column(name = "unit_code")
    private String unitCode;
    private int factor;
    private String gtin;

    public ProductUnit(UUID productId, String unitCode, int factor, String gtin) {
        this.productId = productId;
        this.unitCode = unitCode;
        this.factor = factor;
        this.gtin = gtin;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @EqualsAndHashCode
    public static class Key implements Serializable {
        private UUID productId;
        private String unitCode;
    }
}
