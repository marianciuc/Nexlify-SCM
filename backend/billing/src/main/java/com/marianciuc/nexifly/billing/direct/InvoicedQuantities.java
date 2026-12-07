package com.marianciuc.nexifly.billing.direct;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * What of a sales order is already invoiced, per order line in base units (spec §4.3, plan decision 3): per line of a
 * non-cancelled DIRECT invoice its current base quantity — the {@code base_quantity} of its latest non-cancelled
 * correction row (a correction row holds the state after it), else its own. That is the line's base plus the
 * {@code after − before} base of each of its corrections. Pro formas and advances invoice no quantity.
 */
@Component
@RequiredArgsConstructor
public class InvoicedQuantities {

    private final JdbcTemplate jdbc;

    public Map<UUID, Integer> byOrderLine(UUID issuerCompanyId, UUID salesOrderId) {
        Map<UUID, Integer> out = new HashMap<>();
        jdbc.query("""
                WITH lines AS (
                    SELECT l.id, l.sales_order_line_id, l.base_quantity
                    FROM invoice_lines l
                    JOIN invoices i ON i.id = l.invoice_id
                    WHERE i.issuer_company_id = ? AND i.sales_order_id = ? AND i.kind = 'DIRECT'
                      AND i.status <> 'CANCELLED' AND l.sales_order_line_id IS NOT NULL AND l.base_quantity IS NOT NULL
                ), latest AS (
                    SELECT DISTINCT ON (r.corrects_line_id) r.corrects_line_id, r.base_quantity
                    FROM invoice_lines r
                    JOIN invoices c ON c.id = r.invoice_id
                    WHERE c.kind = 'DIRECT_CORRECTION' AND c.status <> 'CANCELLED'
                      AND r.corrects_line_id IN (SELECT id FROM lines)
                    ORDER BY r.corrects_line_id, c.issued_at DESC, c.number DESC
                )
                SELECT lines.sales_order_line_id, SUM(COALESCE(latest.base_quantity, lines.base_quantity)) AS invoiced
                FROM lines LEFT JOIN latest ON latest.corrects_line_id = lines.id
                GROUP BY lines.sales_order_line_id
                """, rs -> {
            out.put(rs.getObject("sales_order_line_id", UUID.class), rs.getInt("invoiced"));
        }, issuerCompanyId, salesOrderId);
        return out;
    }
}
