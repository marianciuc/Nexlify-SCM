package com.marianciuc.nexifly.inventory.stock;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** One line of a batch card: document, counterpart, signed quantity, balance after (two-way traceability). */
@Entity
@Table(name = "batch_movements")
@Getter
@Setter
public class BatchMovement {

    @Id
    private UUID id = UUID.randomUUID();
    @Column(name = "batch_id")
    private UUID batchId;
    private Instant at;
    @Column(name = "document_no")
    private String documentNo;
    /** PZ | PZK | WZ | MM | RW | PW | INW. */
    @Column(name = "document_type")
    private String documentType;
    private String target = "";
    @Column(name = "target_short")
    private String targetShort = "";
    @Column(name = "order_id")
    private UUID orderId;
    @Column(name = "order_no")
    private String orderNo;
    @Column(name = "buyer_company_id")
    private UUID buyerCompanyId;
    @Column(name = "buyer_name")
    private String buyerName;
    private Boolean delivered;
    private int quantity;
    @Column(name = "balance_after")
    private int balanceAfter;
    @Column(name = "unit_cost")
    private BigDecimal unitCost = BigDecimal.ZERO;
    /** Counterparty of the document that booked the movement (direct sale / purchase); null otherwise. */
    @Column(name = "counterparty_id")
    private UUID counterpartyId;
    /** User id that booked the movement through a stock document; null for transfers, saga and system rows. */
    private String actor;
}
