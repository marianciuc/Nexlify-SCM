package com.marianciuc.nexifly.billing.direct;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** One row of {@code invoice_rate_totals} (V3): the totals of an invoice at one VAT code, stored at issue. */
@Entity
@Table(name = "invoice_rate_totals")
@IdClass(InvoiceRateTotal.Key.class)
@Getter
@Setter
@NoArgsConstructor
class InvoiceRateTotal {

    @Id
    @Column(name = "invoice_id")
    private UUID invoiceId;
    @Id
    @Column(name = "vat_code")
    private String vatCode;
    private BigDecimal net;
    private BigDecimal vat;
    private BigDecimal gross;

    @Getter
    @Setter
    @NoArgsConstructor
    @EqualsAndHashCode
    static class Key implements Serializable {
        private UUID invoiceId;
        private String vatCode;
    }
}
