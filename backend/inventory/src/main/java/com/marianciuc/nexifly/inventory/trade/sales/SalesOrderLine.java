package com.marianciuc.nexifly.inventory.trade.sales;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** One line of a sales order: quantity in the line unit and in base units, the price and the issued quantity. */
@Entity
@Table(name = "sales_order_lines")
@Getter
@Setter
public class SalesOrderLine {

    @Id
    private UUID id;
    @Column(name = "order_id")
    private UUID orderId;
    @Column(name = "line_no")
    private int lineNo;
    @Column(name = "product_id")
    private UUID productId;
    @Column(name = "unit_code")
    private String unitCode;
    private int quantity;
    @Column(name = "base_quantity")
    private int baseQuantity;
    /** Per line unit, scale 4; null while no price is known (a MANUAL line the user has not priced yet). */
    @Column(name = "net_price")
    private BigDecimal netPrice;
    @Column(name = "discount_pct")
    private BigDecimal discountPct = BigDecimal.ZERO;
    @Column(name = "price_source")
    private String priceSource;
    @Column(name = "vat_rate")
    private String vatRate;
    @Column(name = "line_net")
    private BigDecimal lineNet;
    @Column(name = "line_vat")
    private BigDecimal lineVat;
    @Column(name = "line_gross")
    private BigDecimal lineGross;
    @Column(name = "issued_base")
    private int issuedBase;
    /** Base units invoiced by direct invoices, net of corrections and cancellations (billing-events, WS-3). */
    @Column(name = "invoiced_base")
    private int invoicedBase;
}
