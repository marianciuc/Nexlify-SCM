package com.marianciuc.nexifly.inventory.trade;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * What one posted document line sold or bought, for the trade reports. Written when a WZ (SALE) or PZ (PURCHASE) of an
 * order is posted, flagged {@code reversedAt} when it is reversed.
 */
@Entity
@Table(name = "trade_line_facts")
@Getter
@Setter
public class TradeLineFact {

    public static final String SALE = "SALE";
    public static final String PURCHASE = "PURCHASE";

    @Id
    @Column(name = "document_line_id")
    private UUID documentLineId;
    private String kind;
    @Column(name = "company_id")
    private UUID companyId;
    @Column(name = "order_id")
    private UUID orderId;
    @Column(name = "order_line_id")
    private UUID orderLineId;
    @Column(name = "product_id")
    private UUID productId;
    @Column(name = "counterparty_id")
    private UUID counterpartyId;
    @Column(name = "warehouse_id")
    private UUID warehouseId;
    @Column(name = "posted_at")
    private Instant postedAt;
    @Column(name = "base_quantity")
    private int baseQuantity;
    @Column(name = "amount_net")
    private BigDecimal amountNet;
    @Column(name = "cost_net")
    private BigDecimal costNet;
    @Column(name = "reversed_at")
    private Instant reversedAt;
}
