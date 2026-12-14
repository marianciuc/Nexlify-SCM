package com.marianciuc.nexifly.billing.invoice;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "invoice_lines")
@Getter
@Setter
@NoArgsConstructor
public class InvoiceLine {

    @Id
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "invoice_id")
    private Invoice invoice;
    @Column(name = "line_no")
    private int lineNo;
    private String sku;
    private String name;
    private BigDecimal quantity;
    private String unit;
    @Column(name = "unit_price_net")
    private BigDecimal unitPriceNet;
    @Column(name = "vat_rate")
    private BigDecimal vatRate;
    @Column(name = "net_amount")
    private BigDecimal net;
    @Column(name = "vat_amount")
    private BigDecimal vat;
    @Column(name = "gross_amount")
    private BigDecimal gross;
    @Column(name = "sales_order_line_id")
    private UUID salesOrderLineId;
    @Column(name = "product_id")
    private UUID productId;
    @Column(name = "vat_code")
    private String vatCode;
    @Column(name = "base_quantity")
    private Integer baseQuantity;
    @Column(name = "corrects_line_id")
    private UUID correctsLineId;
    @Column(name = "before_quantity")
    private BigDecimal beforeQuantity;
    @Column(name = "before_unit_price_net")
    private BigDecimal beforeUnitPriceNet;
    @Column(name = "before_vat_code")
    private String beforeVatCode;
    @Column(name = "before_net_amount")
    private BigDecimal beforeNet;
    @Column(name = "category_id")
    private String categoryId;
    @Column(name = "commission_rate_pct")
    private BigDecimal commissionRatePct;
}
