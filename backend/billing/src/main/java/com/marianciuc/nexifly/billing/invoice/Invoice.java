package com.marianciuc.nexifly.billing.invoice;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import com.marianciuc.nexifly.billing.common.AssignedIdEntity;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Issued invoice with the art. 106e snapshot of both parties (immutable after issue except money/status, I3). */
@Entity
@Table(name = "invoices")
@Getter
@Setter
@NoArgsConstructor
public class Invoice extends AssignedIdEntity<UUID> {

    @Id
    private UUID id;
    private String number;
    @Enumerated(EnumType.STRING)
    private InvoiceKind kind;
    @Enumerated(EnumType.STRING)
    private InvoiceStatus status;
    @Column(name = "order_id")
    private UUID orderId;
    @Column(name = "order_number")
    private String orderNumber;
    @Column(name = "issuer_company_id")
    private UUID issuerCompanyId;
    @Column(name = "buyer_company_id")
    private UUID buyerCompanyId;
    @Column(name = "issuer_name")
    private String issuerName;
    @Column(name = "issuer_nip")
    private String issuerNip;
    @Column(name = "issuer_address")
    private String issuerAddress;
    @Column(name = "issuer_iban")
    private String issuerIban;
    @Column(name = "buyer_name")
    private String buyerName;
    @Column(name = "buyer_nip")
    private String buyerNip;
    @Column(name = "buyer_address")
    private String buyerAddress;
    @Column(name = "seller_name")
    private String sellerName;
    @Column(name = "issued_at")
    private Instant issuedAt;
    @Column(name = "sale_date")
    private LocalDate saleDate;
    @Column(name = "due_at")
    private Instant dueAt;
    private String currency = "PLN";
    @Column(name = "net_amount")
    private BigDecimal net;
    @Column(name = "vat_amount")
    private BigDecimal vat;
    @Column(name = "gross_amount")
    private BigDecimal gross;
    @Column(name = "paid_amount")
    private BigDecimal paid = Amounts.ZERO;
    @Column(name = "credited_amount")
    private BigDecimal credited = Amounts.ZERO;
    /** Σ live payment allocations (signed), V7; changed only through this entity, never by a bare UPDATE. */
    @Column(name = "settled_amount")
    private BigDecimal settled = Amounts.ZERO;
    @Column(name = "commission_net")
    private BigDecimal commissionNet;
    @Column(name = "commission_rate")
    private BigDecimal commissionRate;
    @Column(name = "corrects_invoice_id")
    private UUID correctsInvoiceId;
    @Column(name = "dispute_number")
    private String disputeNumber;
    private String reason;
    private String period;
    @Column(name = "transfer_id")
    private UUID transferId;
    @Column(name = "ksef_number")
    private String ksefNumber;
    @Enumerated(EnumType.STRING)
    @Column(name = "source_type")
    private InvoiceSourceType sourceType = InvoiceSourceType.ORDER;
    @Column(name = "sales_order_id")
    private UUID salesOrderId;
    @Column(name = "sales_order_number")
    private String salesOrderNumber;
    @Column(name = "buyer_counterparty_id")
    private UUID buyerCounterpartyId;
    @Column(name = "issuer_street")
    private String issuerStreet;
    @Column(name = "issuer_postal_code")
    private String issuerPostalCode;
    @Column(name = "issuer_city")
    private String issuerCity;
    @Column(name = "issuer_country")
    private String issuerCountry;
    @Column(name = "buyer_street")
    private String buyerStreet;
    @Column(name = "buyer_postal_code")
    private String buyerPostalCode;
    @Column(name = "buyer_city")
    private String buyerCity;
    @Column(name = "buyer_country")
    private String buyerCountry;
    @Column(name = "payment_term_days")
    private Integer paymentTermDays;
    @Column(name = "payment_method")
    private String paymentMethod;
    @Column(name = "split_payment")
    private boolean splitPayment;
    @Column(name = "sale_date_from")
    private LocalDate saleDateFrom;
    @Column(name = "advance_paid_at")
    private LocalDate advancePaidAt;
    @Column(name = "fa_kind")
    private String faKind;
    @Column(name = "exemption_basis_kind")
    private String exemptionBasisKind;
    @Column(name = "exemption_basis_text")
    private String exemptionBasisText;
    @Enumerated(EnumType.STRING)
    @Column(name = "ksef_status")
    private KsefStatus ksefStatus = KsefStatus.NOT_APPLICABLE;
    @Column(name = "ksef_reference")
    private String ksefReference;
    @Column(name = "ksef_error_code")
    private String ksefErrorCode;
    @Column(name = "ksef_error_text")
    private String ksefErrorText;
    @Column(name = "ksef_accepted_at")
    private Instant ksefAcceptedAt;
    @Column(name = "xml_sha256")
    private String xmlSha256;
    @Version
    private long version;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "updated_at")
    private Instant updatedAt;

    @OneToMany(mappedBy = "invoice", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("lineNo")
    private List<InvoiceLine> lines = new ArrayList<>();

    public void addLine(InvoiceLine line) {
        line.setInvoice(this);
        line.setLineNo(lines.size() + 1);
        lines.add(line);
    }

    /** What is still owed: gross − credited − paid, never below zero (0 for cancelled / corrected / corrections). */
    public BigDecimal balance() {
        if (kind == InvoiceKind.CORRECTION || status == InvoiceStatus.CANCELLED || status == InvoiceStatus.CORRECTED) {
            return Amounts.ZERO;
        }
        return Amounts.max0(gross.subtract(credited).subtract(paid));
    }

    /** gross − credited: the amount that settles the invoice. */
    public BigDecimal payable() {
        return Amounts.scale(gross.subtract(credited));
    }

    public boolean acceptsPayments() {
        return (kind == InvoiceKind.GOODS || kind == InvoiceKind.TRANSPORT || kind == InvoiceKind.COMMISSION)
                && status.isOpen();
    }

    @PrePersist
    void prePersist() {
        Instant now = Instant.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = Instant.now();
    }
}
