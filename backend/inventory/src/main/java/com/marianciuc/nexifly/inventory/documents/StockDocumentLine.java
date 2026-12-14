package com.marianciuc.nexifly.inventory.documents;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Transient;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Document line; {@code batchId} links the line to the batch (cost layer) it received into / issued from. */
@Entity
@Table(name = "stock_document_lines")
@Getter
@Setter
public class StockDocumentLine {

    @Id
    private UUID id;
    @Column(name = "document_id")
    private UUID documentId;
    @Column(name = "line_no")
    private int lineNo;
    @Column(name = "line_key")
    private String lineKey;
    @Column(name = "offer_id")
    private UUID offerId;
    /** The product id as the caller typed it (not stored: posting resolves it, the stored column is {@code offerId}). */
    @Transient
    private String requestedProductId;
    @Column(name = "batch_id")
    private UUID batchId;
    @Column(name = "product_name")
    private String productName = "";
    @Column(name = "short_name")
    private String shortName = "";
    private String gtin;
    private String unit = "szt.";
    /** The unit text as the caller typed it (not stored: posting converts it, the stored columns are {@code entered*}). */
    @Transient
    private String requestedUnit;
    /** Quantity and unit code as entered when the line was entered in an additional unit of the product; else null. */
    @Column(name = "entered_quantity")
    private Integer enteredQuantity;
    @Column(name = "entered_unit")
    private String enteredUnit;
    /** Unit price as entered (per entered unit); set on received lines entered in an additional unit. */
    @Column(name = "entered_price")
    private BigDecimal enteredPrice;
    @Column(name = "batch_no")
    private String batchNo = "";
    @Column(name = "expires_at")
    private LocalDate expiresAt;
    /** Where a receipt line is to be put away (code); blank = the warehouse's default location. */
    @Column(name = "location_code")
    private String locationCode;
    private int quantity;
    private BigDecimal price = BigDecimal.ZERO;
    @Column(name = "weight_kg_per_unit")
    private BigDecimal weightKgPerUnit = BigDecimal.ZERO;
    private BigDecimal allocated = BigDecimal.ZERO;
    @Column(name = "unit_cost")
    private BigDecimal unitCost = BigDecimal.ZERO;
    private BigDecimal value = BigDecimal.ZERO;
    /** The trade order line this document line issues / receives; null on every other line. */
    @Column(name = "order_line_id")
    private UUID orderLineId;
    /** {@code STOCKTAKE_MIXUP} on the lines of an accepted mix-up pair; null on ordinary lines. */
    private String reason;
    /** The other line of a compensated pair. */
    @Column(name = "linked_line_id")
    private UUID linkedLineId;
}
