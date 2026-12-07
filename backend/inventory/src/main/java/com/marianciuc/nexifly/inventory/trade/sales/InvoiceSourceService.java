package com.marianciuc.nexifly.inventory.trade.sales;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.trade.sales.InvoiceSourceDtos.InvoiceSourceView;
import com.marianciuc.nexifly.inventory.trade.sales.InvoiceSourceDtos.SourceCounterparty;
import com.marianciuc.nexifly.inventory.trade.sales.InvoiceSourceDtos.SourceIssue;
import com.marianciuc.nexifly.inventory.trade.sales.InvoiceSourceDtos.SourceIssueLine;
import com.marianciuc.nexifly.inventory.trade.sales.InvoiceSourceDtos.SourceLine;

/** The invoice snapshot of a sales order: lines with product facts, the customer's current row and the posted WZ. */
@Service
public class InvoiceSourceService {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final SalesOrderRepository orders;
    private final SalesOrderLineRepository lines;
    private final NamedParameterJdbcTemplate jdbc;

    public InvoiceSourceService(SalesOrderRepository orders, SalesOrderLineRepository lines,
                                NamedParameterJdbcTemplate jdbc) {
        this.orders = orders;
        this.lines = lines;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public InvoiceSourceView snapshot(UUID companyId, UUID orderId) {
        SalesOrder order = orders.findByIdAndCompanyId(orderId, companyId).orElseThrow(
                () -> new NotFoundException(SalesOrderService.SALES_ORDER_NOT_FOUND, "Sales order not found"));
        List<SalesOrderLine> orderLines = lines.findByOrderIdOrderByLineNo(orderId);
        return new InvoiceSourceView(order.getId(), order.getCompanyId(), order.getNumber(), order.getStatus(),
                order.getOrderDate(), order.getDueDate(), order.getPaymentTermDays(), order.getCustomerRef(),
                order.getTotalNet(), order.getTotalGross(), counterparty(companyId, order.getCounterpartyId()),
                sourceLines(companyId, orderLines), issues(companyId, orderId));
    }

    /** Only a row of the order's own company: a foreign row is never disclosed, even if an id were mixed up. */
    private SourceCounterparty counterparty(UUID companyId, UUID id) {
        return jdbc.query("""
                SELECT id, name, nip, street, postal_code, city, country FROM counterparties
                WHERE id = :id AND company_id = :company""",
                Map.of("id", id, "company", companyId), rs -> rs.next()
                        ? new SourceCounterparty(rs.getObject("id", UUID.class), rs.getString("name"),
                                rs.getString("nip"), rs.getString("street"), rs.getString("postal_code"),
                                rs.getString("city"), rs.getString("country"))
                        : null);
    }

    private List<SourceLine> sourceLines(UUID companyId, List<SalesOrderLine> orderLines) {
        if (orderLines.isEmpty()) {
            return List.of();
        }
        Map<UUID, String[]> products = new LinkedHashMap<>();
        jdbc.query("SELECT id, sku, name, base_unit FROM products WHERE id IN (:ids) AND company_id = :company",
                Map.of("ids", orderLines.stream().map(SalesOrderLine::getProductId).distinct().toList(),
                        "company", companyId),
                rs -> {
                    products.put(rs.getObject("id", UUID.class), new String[] {rs.getString("sku"),
                            rs.getString("name"), rs.getString("base_unit")});
                });
        List<SourceLine> out = new ArrayList<>();
        for (SalesOrderLine l : orderLines) {
            String[] p = products.getOrDefault(l.getProductId(), new String[] {null, null, null});
            out.add(new SourceLine(l.getId(), l.getLineNo(), l.getProductId(), p[0], p[1], l.getUnitCode(), p[2],
                    l.getQuantity(), l.getBaseQuantity(), l.getIssuedBase(), unitNetPrice(l), l.getLineNet(),
                    l.getLineGross(), l.getVatRate()));
        }
        return out;
    }

    /** {@code round4(netPrice x (1 - discountPct / 100))} HALF_EVEN; null when the line has no price. */
    static BigDecimal unitNetPrice(SalesOrderLine l) {
        if (l.getNetPrice() == null) {
            return null;
        }
        BigDecimal discount = l.getDiscountPct() == null ? BigDecimal.ZERO : l.getDiscountPct();
        return l.getNetPrice().multiply(BigDecimal.ONE.subtract(discount.divide(HUNDRED)))
                .setScale(4, RoundingMode.HALF_EVEN);
    }

    private List<SourceIssue> issues(UUID companyId, UUID orderId) {
        Map<UUID, List<SourceIssueLine>> byDoc = new LinkedHashMap<>();
        Map<UUID, SourceIssue> heads = new LinkedHashMap<>();
        jdbc.query("""
                SELECT d.id, d.number, d.posted_at, l.order_line_id, l.quantity
                FROM stock_documents d JOIN stock_document_lines l ON l.document_id = d.id
                WHERE d.owner_company_id = :company AND d.sales_order_id = :order AND d.type = 'WZ'
                  AND d.status = 'POSTED' AND l.order_line_id IS NOT NULL
                ORDER BY d.posted_at, d.id, l.line_no""", Map.of("company", companyId, "order", orderId), rs -> {
            UUID doc = rs.getObject("id", UUID.class);
            Timestamp at = rs.getTimestamp("posted_at");
            heads.computeIfAbsent(doc, k -> {
                try {
                    return new SourceIssue(doc, rs.getString("number"),
                            at.toInstant().atZone(NexlifyTime.ZONE).toLocalDate(), at.toInstant(), null);
                } catch (java.sql.SQLException e) {
                    throw new IllegalStateException(e);
                }
            });
            byDoc.computeIfAbsent(doc, k -> new ArrayList<>())
                    .add(new SourceIssueLine(rs.getObject("order_line_id", UUID.class), rs.getInt("quantity")));
        });
        return heads.values().stream()
                .map(h -> new SourceIssue(h.documentId(), h.number(), h.postedDate(), h.postedAt(),
                        byDoc.get(h.documentId())))
                .toList();
    }
}
