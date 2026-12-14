package com.marianciuc.nexifly.inventory.trade.purchase;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** One line of a purchase order: quantity in the line unit and in base units, the price and the received quantity. */
@Entity
@Table(name = "purchase_order_lines")
@Getter
@Setter
public class PurchaseOrderLine {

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
    /** Per line unit, scale 4; null while no price is known (neither typed nor defaulted from a past purchase). */
    @Column(name = "net_price")
    private BigDecimal netPrice;
    @Column(name = "vat_rate")
    private String vatRate;
    @Column(name = "line_net")
    private BigDecimal lineNet;
    @Column(name = "line_vat")
    private BigDecimal lineVat;
    @Column(name = "line_gross")
    private BigDecimal lineGross;
    @Column(name = "received_base")
    private int receivedBase;
}
