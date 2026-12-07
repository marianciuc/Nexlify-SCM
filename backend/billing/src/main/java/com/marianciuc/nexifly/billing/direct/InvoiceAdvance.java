package com.marianciuc.nexifly.billing.direct;

import java.math.BigDecimal;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * What a settlement invoice (ROZ, {@code invoiceId}) deducted from one advance invoice at one VAT code. Rows are
 * kept when the ROZ is cancelled (the cancelled invoice still shows what it had deducted); everything that computes
 * what is left of an advance counts only rows of non-cancelled settlement invoices.
 */
@Entity
@Table(name = "invoice_advances")
@Getter
@Setter
@NoArgsConstructor
public class InvoiceAdvance extends AssignedIdEntity<UUID> {

    @Id
    private UUID id;
    @Column(name = "invoice_id")
    private UUID invoiceId;
    @Column(name = "advance_invoice_id")
    private UUID advanceInvoiceId;
    @Column(name = "vat_code")
    private String vatCode;
    private BigDecimal gross;
    private BigDecimal net;
    private BigDecimal vat;
}
