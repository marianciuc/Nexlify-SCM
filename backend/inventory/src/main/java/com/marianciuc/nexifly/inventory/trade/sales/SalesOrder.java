package com.marianciuc.nexifly.inventory.trade.sales;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

/** A direct sales order (ZS) of a company; its lines are {@link SalesOrderLine}s. Never holds stock. */
@Entity
@Table(name = "sales_orders")
@Getter
@Setter
public class SalesOrder {

    public static final String DRAFT = "DRAFT";
    public static final String CONFIRMED = "CONFIRMED";
    public static final String PARTIALLY_ISSUED = "PARTIALLY_ISSUED";
    public static final String ISSUED = "ISSUED";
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
    @Column(name = "due_date")
    private LocalDate dueDate;
    @Column(name = "payment_term_days")
    private int paymentTermDays;
    @Column(name = "customer_ref")
    private String customerRef;
    private String note;
    @Column(name = "total_net")
    private BigDecimal totalNet = BigDecimal.ZERO;
    @Column(name = "total_vat")
    private BigDecimal totalVat;
    @Column(name = "total_gross")
    private BigDecimal totalGross;
    @Column(name = "invoice_status")
    private String invoiceStatus = "NOT_INVOICED";
    /** An advance invoice covers the whole order: it counts as invoiced whatever the lines say (WS-3). */
    @Column(name = "advance_covered")
    private boolean advanceCovered;
    /**
     * Gross of the order's live advances (WS-4 §5.9): + ADVANCE issued, − ADVANCE cancelled, ± the signed gross of a
     * KOR_ZAL issued / cancelled. While above zero the order cannot be cancelled. May dip below zero between events.
     */
    @Column(name = "advance_gross")
    private BigDecimal advanceGross = BigDecimal.ZERO;
    /** Own-fleet delivery of the order (WS-6, V31). */
    @Embedded
    private SalesOrderDelivery delivery = new SalesOrderDelivery();
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "created_by")
    private String createdBy;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Column(name = "updated_by")
    private String updatedBy;
    @Column(name = "confirmed_at")
    private Instant confirmedAt;
    @Column(name = "closed_at")
    private Instant closedAt;
    @Version
    private long version;
}
