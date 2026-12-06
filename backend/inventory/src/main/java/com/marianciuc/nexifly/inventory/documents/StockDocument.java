package com.marianciuc.nexifly.inventory.documents;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

/** Warehouse stock document PZ/PZK/WZ/MM/RW/PW/INW (vault 34 §4). FSM: DRAFT → POSTED → CANCELLED (storno); DRAFT → CANCELLED. */
@Entity
@Table(name = "stock_documents")
@Getter
@Setter
public class StockDocument {

    public static final String DRAFT = "DRAFT";
    public static final String POSTED = "POSTED";
    public static final String CANCELLED = "CANCELLED";

    @Id
    private UUID id;
    @Column(name = "owner_company_id")
    private UUID ownerCompanyId;
    private String type;
    private String number;
    private String status = DRAFT;
    @Column(name = "warehouse_id")
    private UUID warehouseId;
    @Column(name = "target_warehouse_id")
    private UUID targetWarehouseId;
    @Column(name = "doc_date")
    private LocalDate docDate;
    @Column(name = "supplier_name")
    private String supplierName;
    @Column(name = "supplier_doc_no")
    private String supplierDocNo;
    private String reason;
    private String transport;
    private String note;
    /** Set by the opening-stock import only; such a PW holds every product of a warehouse. */
    @Column(name = "opening_balance")
    private boolean openingBalance;
    @Column(name = "ref_doc_no")
    private String refDocNo;
    /** JSON {@code CostCorrection}. */
    @Column(name = "correction")
    private String correctionJson;
    /** JSON {@code StockDocCost[]}. */
    @Column(name = "costs")
    private String costsJson = "[]";
    private String counterparty = "";
    @Column(name = "order_id")
    private UUID orderId;
    @Column(name = "order_no")
    private String orderNo;
    @Column(name = "auto_trip_no")
    private String autoTripNo;
    /** Counterparty of a direct sale / purchase (or typed by a client on a plain document); no foreign key yet. */
    @Column(name = "counterparty_id")
    private UUID counterpartyId;
    /** Written only by {@code StockDocumentService.saveDraftLinked}. */
    @Column(name = "sales_order_id")
    private UUID salesOrderId;
    @Column(name = "purchase_order_id")
    private UUID purchaseOrderId;
    @Column(name = "trade_order_no")
    private String tradeOrderNo;
    @Column(name = "stocktake_id")
    private UUID stocktakeId;
    private BigDecimal value = BigDecimal.ZERO;
    @Column(name = "created_by")
    private String createdBy;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "posted_at")
    private Instant postedAt;
    @Column(name = "posted_by")
    private String postedBy;
    @Column(name = "cancelled_at")
    private Instant cancelledAt;
    @Column(name = "cancelled_by")
    private String cancelledBy;
    @Column(name = "cancel_reason")
    private String cancelReason;
    @Version
    private Long version;

    /** True when the document belongs to a direct sales or purchase order. */
    public boolean isTradeLinked() {
        return salesOrderId != null || purchaseOrderId != null;
    }

    public boolean isDraft() {
        return DRAFT.equals(status);
    }

    public boolean isPosted() {
        return POSTED.equals(status);
    }
}
