package com.marianciuc.nexifly.inventory.trade.sales;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.documents.StockDocument;
import com.marianciuc.nexifly.inventory.documents.StockDocumentLine;
import com.marianciuc.nexifly.inventory.documents.TradeDocumentPort;
import com.marianciuc.nexifly.inventory.trade.TradeEvents;
import com.marianciuc.nexifly.inventory.trade.TradeLineFact;
import com.marianciuc.nexifly.inventory.trade.TradeLineFactRepository;

import jakarta.persistence.EntityManager;

/**
 * The WZ side of a sales order: checks the lines of a linked document against the order, and on posting / storno keeps
 * {@code sales_order_lines.issued_base}, the order status, {@code trade_line_facts} and the {@code DirectSaleIssued}
 * event in step with the posted documents.
 *
 * <p><b>Lock order.</b> {@link StockDocumentService} calls this inside the document transaction, after it holds the
 * document row and the batch rows (post and storno alike). So the order row is always the LAST lock of a document
 * operation: {@code document -> batches -> order}. Order commands (confirm, cancel, close, issue) hold the order row
 * and never wait for a batch or a document row of another transaction ({@link SalesIssueService} reads batches without
 * {@code FOR UPDATE}), hence no cycle exists. The order row also serialises concurrent WZ of one order, so the
 * cumulative revenue of a line is computed in a stable order.
 *
 * <p>Everything here reads through SQL after {@code flush()}: the document service saves lines and status through JPA
 * and has not flushed them yet when it calls the port.
 */
@Component
public class SalesDocumentListener implements TradeDocumentPort {

    public static final String TRADE_DOCUMENT_LINE_MISMATCH = "TRADE_DOCUMENT_LINE_MISMATCH";
    public static final String SALES_ORDER_OVER_ISSUE = "SALES_ORDER_OVER_ISSUE";
    public static final String TRADE_DOCUMENT_PRODUCT_NOT_IN_ORDER = "TRADE_DOCUMENT_PRODUCT_NOT_IN_ORDER";

    private record OrderLineRef(UUID id, UUID productId) {
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final EntityManager em;
    private final SalesOrderRepository orders;
    private final SalesOrderLineRepository lineRepository;
    private final TradeLineFactRepository facts;
    private final TradeEvents events;
    private final Clock clock;

    public SalesDocumentListener(NamedParameterJdbcTemplate jdbc, EntityManager em, SalesOrderRepository orders,
                                 SalesOrderLineRepository lineRepository, TradeLineFactRepository facts,
                                 TradeEvents events, Clock clock) {
        this.jdbc = jdbc;
        this.em = em;
        this.orders = orders;
        this.lineRepository = lineRepository;
        this.facts = facts;
        this.events = events;
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------------ beforeSave

    @Override
    public void beforeSave(StockDocument doc, List<StockDocumentLine> lines) {
        if (doc.getSalesOrderId() == null) {
            return;
        }
        if (!"WZ".equals(doc.getType())) {
            throw new ValidationException(TRADE_DOCUMENT_LINE_MISMATCH, "A document of a sales order must be a WZ");
        }
        Map<UUID, OrderLineRef> byId = new LinkedHashMap<>();
        Map<UUID, List<UUID>> byProduct = new HashMap<>();
        jdbc.query("""
                SELECT l.id, l.product_id FROM sales_order_lines l JOIN sales_orders o ON o.id = l.order_id
                WHERE l.order_id = :order AND o.company_id = :company ORDER BY l.line_no
                """, new MapSqlParameterSource("order", doc.getSalesOrderId()).addValue("company",
                doc.getOwnerCompanyId()), rs -> {
            UUID id = rs.getObject("id", UUID.class);
            UUID product = rs.getObject("product_id", UUID.class);
            byId.put(id, new OrderLineRef(id, product));
            byProduct.computeIfAbsent(product, k -> new ArrayList<>()).add(id);
        });
        for (StockDocumentLine l : lines) {
            UUID product = product(l);
            UUID orderLine = l.getOrderLineId();
            if (orderLine != null) {
                OrderLineRef ref = byId.get(orderLine);
                if (ref == null) {
                    throw new ValidationException(TRADE_DOCUMENT_LINE_MISMATCH,
                            "Line " + l.getLineNo() + " does not belong to the order of the document");
                }
                if (product != null && !product.equals(ref.productId())) {
                    throw new ValidationException(TRADE_DOCUMENT_LINE_MISMATCH,
                            "Line " + l.getLineNo() + " is not the product of its order line");
                }
                continue;
            }
            List<UUID> candidates = product == null ? List.of() : byProduct.getOrDefault(product, List.of());
            if (candidates.isEmpty()) {
                throw new ValidationException(TRADE_DOCUMENT_PRODUCT_NOT_IN_ORDER,
                        "Line " + l.getLineNo() + " is not a product of the order");
            }
            if (candidates.size() > 1) {
                throw new ValidationException(TRADE_DOCUMENT_LINE_MISMATCH,
                        "Line " + l.getLineNo() + " must name its order line: the product is on several lines");
            }
            l.setOrderLineId(candidates.getFirst());
        }
    }

    // ------------------------------------------------------------------------------------------------ onPosted

    @Override
    public void onPosted(StockDocument doc, List<StockDocumentLine> lines) {
        if (doc.getSalesOrderId() == null) {
            return;
        }
        em.flush();
        SalesOrder order = lock(doc);
        // a closed (or otherwise finished) order takes no more issues: the whole posting rolls back
        if (!SalesOrder.CONFIRMED.equals(order.getStatus()) && !SalesOrder.PARTIALLY_ISSUED.equals(order.getStatus())) {
            throw new ConflictException(SalesOrderService.SALES_ORDER_INVALID_TRANSITION,
                    "Cannot issue an order in status " + order.getStatus());
        }
        List<SalesOrderLine> orderLines = lineRepository.findByOrderIdOrderByLineNo(order.getId());
        Map<UUID, SalesOrderLine> byId = new HashMap<>();
        orderLines.forEach(l -> byId.put(l.getId(), l));
        List<StockDocumentLine> mine = linked(lines);
        // what other posted documents issued, so that this document's lines continue the cumulative sum
        Map<UUID, Long> running = new HashMap<>(issued(order, doc.getId()));
        // what the non-reversed facts of the lines already hold (this document has written none yet)
        Map<UUID, BigDecimal> booked = new HashMap<>(bookedRevenue(order));
        List<TradeLineFact> written = new ArrayList<>(mine.size());
        for (StockDocumentLine l : mine) {
            SalesOrderLine ol = byId.get(l.getOrderLineId());
            if (ol == null) {
                throw new IllegalStateException("Order line " + l.getOrderLineId() + " not found");
            }
            long before = running.getOrDefault(ol.getId(), 0L);
            long after = before + l.getQuantity();
            running.put(ol.getId(), after);
            if (after > ol.getBaseQuantity()) {
                throw new ValidationException(SALES_ORDER_OVER_ISSUE, "Product " + sku(ol.getProductId())
                        + ": ordered " + ol.getBaseQuantity() + ", the document would issue " + after);
            }
            TradeLineFact fact = new TradeLineFact();
            fact.setDocumentLineId(l.getId());
            fact.setKind(TradeLineFact.SALE);
            fact.setCompanyId(doc.getOwnerCompanyId());
            fact.setOrderId(order.getId());
            fact.setOrderLineId(ol.getId());
            fact.setProductId(ol.getProductId());
            fact.setCounterpartyId(doc.getCounterpartyId());
            fact.setWarehouseId(doc.getWarehouseId());
            fact.setPostedAt(doc.getPostedAt());
            fact.setBaseQuantity(l.getQuantity());
            BigDecimal amount = revenue(ol, after, booked.getOrDefault(ol.getId(), BigDecimal.ZERO.setScale(2)));
            booked.merge(ol.getId(), amount, BigDecimal::add);
            fact.setAmountNet(amount);
            fact.setCostNet(l.getPrice() == null ? null
                    : l.getPrice().multiply(BigDecimal.valueOf(l.getQuantity())).setScale(2, RoundingMode.HALF_EVEN));
            fact.setReversedAt(null);
            written.add(facts.save(fact));
        }
        refresh(order, orderLines, mine);
        events.directSaleIssued(doc, order.getNumber(), false, written);
    }

    // ------------------------------------------------------------------------------------------------ onReversed

    @Override
    public void onReversed(StockDocument doc, List<StockDocumentLine> lines) {
        if (doc.getSalesOrderId() == null) {
            return;
        }
        em.flush();
        SalesOrder order = lock(doc);
        List<SalesOrderLine> orderLines = lineRepository.findByOrderIdOrderByLineNo(order.getId());
        List<StockDocumentLine> mine = linked(lines);
        List<TradeLineFact> reversed = new ArrayList<>(mine.size());
        for (TradeLineFact f : facts.findAllById(mine.stream().map(StockDocumentLine::getId).toList())) {
            if (f.getReversedAt() == null) {
                f.setReversedAt(doc.getCancelledAt() != null ? doc.getCancelledAt() : clock.instant());
                reversed.add(facts.save(f));
            }
        }
        refresh(order, orderLines, mine);
        events.directSaleIssued(doc, order.getNumber(), true, reversed);
    }

    // ------------------------------------------------------------------------------------------------ helpers

    /** Takes the order row; the last lock of the document transaction (see the class comment). */
    private SalesOrder lock(StockDocument doc) {
        return orders.lockByIdAndCompanyId(doc.getSalesOrderId(), doc.getOwnerCompanyId()).orElseThrow(
                () -> new IllegalStateException("Sales order " + doc.getSalesOrderId() + " not found"));
    }

    /** Recomputes {@code issued_base} of the touched order lines from POSTED documents, then the order status. */
    private void refresh(SalesOrder order, List<SalesOrderLine> orderLines, List<StockDocumentLine> touchedDocLines) {
        Set<UUID> touched = new LinkedHashSet<>();
        touchedDocLines.forEach(l -> touched.add(l.getOrderLineId()));
        Map<UUID, Long> issued = issued(order, null);
        for (SalesOrderLine ol : orderLines) {
            if (touched.contains(ol.getId())) {
                ol.setIssuedBase((int) Math.min(Integer.MAX_VALUE, issued.getOrDefault(ol.getId(), 0L)));
            }
        }
        lineRepository.saveAll(orderLines);
        SalesOrderService.recompute(order, orderLines);
        order.setUpdatedAt(clock.instant());
        order.setUpdatedBy(Caller.actor());
        orders.save(order);
    }

    /** Σ base quantities per order line over the lines of POSTED documents of the order (optionally without one). */
    private Map<UUID, Long> issued(SalesOrder order, UUID excludedDocument) {
        Map<UUID, Long> out = new HashMap<>();
        jdbc.query("""
                SELECT l.order_line_id, SUM(l.quantity) AS qty
                FROM stock_document_lines l JOIN stock_documents d ON d.id = l.document_id
                WHERE d.sales_order_id = :order AND d.owner_company_id = :company AND d.status = 'POSTED'
                  AND l.order_line_id IS NOT NULL
                  AND (CAST(:excluded AS uuid) IS NULL OR d.id <> CAST(:excluded AS uuid))
                GROUP BY l.order_line_id
                """, new MapSqlParameterSource("order", order.getId()).addValue("company", order.getCompanyId())
                .addValue("excluded", excludedDocument), rs -> {
            out.put(rs.getObject("order_line_id", UUID.class), rs.getLong("qty"));
        });
        return out;
    }

    /** Σ amount_net of the non-reversed facts per order line of the order. */
    private Map<UUID, BigDecimal> bookedRevenue(SalesOrder order) {
        Map<UUID, BigDecimal> out = new HashMap<>();
        jdbc.query("""
                SELECT order_line_id, SUM(amount_net) AS amount FROM trade_line_facts
                WHERE order_id = :order AND company_id = :company AND kind = 'SALE' AND reversed_at IS NULL
                GROUP BY order_line_id
                """, new MapSqlParameterSource("order", order.getId()).addValue("company", order.getCompanyId()),
                rs -> {
            out.put(rs.getObject("order_line_id", UUID.class), rs.getBigDecimal("amount"));
        });
        return out;
    }

    private String sku(UUID productId) {
        List<String> skus = jdbc.queryForList("SELECT sku FROM products WHERE id = :id",
                new MapSqlParameterSource("id", productId), String.class);
        return skus.isEmpty() ? productId.toString() : skus.getFirst();
    }

    /**
     * Revenue of a document line: {@code round2(net x cumAfter / base)} less what the non-reversed facts of the order
     * line already hold, so the live facts always add up to the rounded share of the issued quantity (no cent is lost
     * or doubled after a middle document is reversed and issued again).
     */
    static BigDecimal revenue(SalesOrderLine line, long after, BigDecimal alreadyBooked) {
        BigDecimal net = line.getLineNet();
        if (net == null || line.getBaseQuantity() <= 0) {
            return BigDecimal.ZERO.setScale(2);
        }
        BigDecimal target = net.multiply(BigDecimal.valueOf(after))
                .divide(BigDecimal.valueOf(line.getBaseQuantity()), 2, RoundingMode.HALF_EVEN);
        return target.subtract(alreadyBooked);
    }

    private static List<StockDocumentLine> linked(List<StockDocumentLine> lines) {
        return lines.stream().filter(l -> l.getOrderLineId() != null)
                .sorted(Comparator.comparingInt(StockDocumentLine::getLineNo)).toList();
    }

    private static UUID product(StockDocumentLine l) {
        return l.getOfferId() != null ? l.getOfferId() : Ids.uuidOrNull(l.getRequestedProductId());
    }
}
