package com.marianciuc.nexifly.billing.invoice;

/** What an invoice was issued from: a marketplace order, an inter-warehouse transfer, a commission period or a sales order. */
public enum InvoiceSourceType {
    ORDER, TRANSFER, COMMISSION, SALES_ORDER
}
