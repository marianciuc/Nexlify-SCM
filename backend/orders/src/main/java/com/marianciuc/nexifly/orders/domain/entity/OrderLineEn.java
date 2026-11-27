package com.marianciuc.nexifly.orders.domain.entity;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Order line with the price snapshot taken at checkout (note 08 I2, note 35 §4). */
@Entity
@Table(name = "order_lines")
@Getter
@Setter
@NoArgsConstructor
public class OrderLineEn {
    @Id
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_id")
    private OrderEn order;
    private int lineNo;
    private String offerId;
    private String masterProductId;
    private String productName;
    private String gtin;
    private int quantity;
    private String unit;
    private BigDecimal unitPriceNet;
    /** Frontend PriceSource: umowa | cennik | prog | bazowa | przetarg. */
    private String priceSource;
    private BigDecimal vatRate;
    private BigDecimal lineNet;
    private BigDecimal lineVat;
    private BigDecimal commissionRatePct;
    private BigDecimal commissionNet;
    private BigDecimal unitCostEstimate;
    /** Leaf category of the master product at T1 (snapshot for OrderSubmitted / profit marts); null when unknown. */
    private String categoryId;
}
