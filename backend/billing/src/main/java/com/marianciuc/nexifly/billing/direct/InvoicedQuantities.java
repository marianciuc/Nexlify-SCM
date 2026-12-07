package com.marianciuc.nexifly.billing.direct;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * What of a sales order is already invoiced, per order line in base units (spec §4.3, plan decision 3): the
 * {@code base_quantity} of the lines of non-cancelled DIRECT invoices plus the signed base deltas
 * ({@code base_quantity} of a DIRECT_CORRECTION line holds the signed change) of non-cancelled corrections of
 * non-cancelled DIRECT invoices. Pro formas and advances invoice no quantity.
 */
@Component
@RequiredArgsConstructor
public class InvoicedQuantities {

    private final JdbcTemplate jdbc;

    public Map<UUID, Integer> byOrderLine(UUID issuerCompanyId, UUID salesOrderId) {
        Map<UUID, Integer> out = new HashMap<>();
        jdbc.query("""
                SELECT l.sales_order_line_id, SUM(l.base_quantity) AS invoiced
                FROM invoice_lines l
                JOIN invoices i ON i.id = l.invoice_id
                LEFT JOIN invoices o ON o.id = i.corrects_invoice_id
                WHERE i.issuer_company_id = ? AND i.sales_order_id = ? AND i.status <> 'CANCELLED'
                  AND l.sales_order_line_id IS NOT NULL AND l.base_quantity IS NOT NULL
                  AND (i.kind = 'DIRECT'
                       OR (i.kind = 'DIRECT_CORRECTION' AND o.kind = 'DIRECT' AND o.status <> 'CANCELLED'))
                GROUP BY l.sales_order_line_id
                """, rs -> {
            out.put(rs.getObject("sales_order_line_id", UUID.class), rs.getInt("invoiced"));
        }, issuerCompanyId, salesOrderId);
        return out;
    }
}
