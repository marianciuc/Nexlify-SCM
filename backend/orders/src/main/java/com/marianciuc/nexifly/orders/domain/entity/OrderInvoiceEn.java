package com.marianciuc.nexifly.orders.domain.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Invoice reference projection from billing-events. */
@Entity
@Table(name = "order_invoices")
@Getter
@Setter
@NoArgsConstructor
public class OrderInvoiceEn {
    @Id
    private UUID invoiceId;
    private UUID orderId;
    private String number;
    /** GOODS | TRANSPORT */
    private String kind;
    private BigDecimal gross;
    private BigDecimal paid;
    /** ISSUED | PARTIALLY_PAID | PAID | CANCELLED */
    private String status;
    private Instant dueAt;
}
