package com.marianciuc.nexifly.inventory.trade.purchase;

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

/** A purchase order (ZZ) of a company to a supplier; its lines are {@link PurchaseOrderLine}s. Never moves stock. */
@Entity
@Table(name = "purchase_orders")
@Getter
@Setter
public class PurchaseOrder {

    public static final String DRAFT = "DRAFT";
    public static final String SENT = "SENT";
    public static final String PARTIALLY_RECEIVED = "PARTIALLY_RECEIVED";
    public static final String RECEIVED = "RECEIVED";
    public static final String CANCELLED = "CANCELLED";
    public static final String CLOSED = "CLOSED";

    @Id
    private UUID id;
    @Column(name = "company_id")
    private UUID companyId;
    private String number;
    private String status = DRAFT;
    @Column(name = "counterparty_id")
    private UUID counterpartyId;
    @Column(name = "cp_name")
    private String cpName;
    @Column(name = "cp_nip")
    private String cpNip;
    @Column(name = "cp_address")
    private String cpAddress;
    @Column(name = "warehouse_id")
    private UUID warehouseId;
    @Column(name = "order_date")
    private LocalDate orderDate;
    @Column(name = "expected_date")
    private LocalDate expectedDate;
    @Column(name = "supplier_ref")
    private String supplierRef;
    private String note;
    @Column(name = "total_net")
    private BigDecimal totalNet = BigDecimal.ZERO;
    @Column(name = "total_vat")
    private BigDecimal totalVat;
    @Column(name = "total_gross")
    private BigDecimal totalGross;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "created_by")
    private String createdBy;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Column(name = "updated_by")
    private String updatedBy;
    @Column(name = "sent_at")
    private Instant sentAt;
    @Column(name = "closed_at")
    private Instant closedAt;
    @Version
    private long version;
}
