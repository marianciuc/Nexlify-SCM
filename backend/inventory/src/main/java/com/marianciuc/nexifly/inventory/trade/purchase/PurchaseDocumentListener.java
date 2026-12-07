package com.marianciuc.nexifly.inventory.trade.purchase;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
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
import com.marianciuc.nexifly.inventory.documents.StockDocument;
import com.marianciuc.nexifly.inventory.documents.StockDocumentLine;
import com.marianciuc.nexifly.inventory.documents.TradeDocumentPort;
import com.marianciuc.nexifly.inventory.trade.OrderLineMatcher;
import com.marianciuc.nexifly.inventory.trade.TradeEvents;
import com.marianciuc.nexifly.inventory.trade.TradeLineFact;
import com.marianciuc.nexifly.inventory.trade.TradeLineFactRepository;

import jakarta.persistence.EntityManager;

/**
 * The PZ side of a purchase order: checks the lines of a linked document against the order, and on posting / storno
 * keeps {@code purchase_order_lines.received_base}, the order status, {@code trade_line_facts} and the
 * {@code DirectPurchaseReceived} event in step with the posted documents. Acts only on a document with a
 * {@code purchase_order_id}; {@code SalesDocumentListener} acts on {@code sales_order_id}.
 *
 * <p><b>Lock order.</b> As on the sales side: {@code StockDocumentService} calls this inside the document transaction,
 * after the document row and the batch rows are held, so the order row is the LAST lock of a post / storno
 * ({@code document -> batches -> order}). Order commands and {@link PurchaseReceiveService} hold the order row only and
 * never wait for a batch or a document row of another transaction, hence no cycle. The order row also serialises
 * concurrent PZ of one order, so cumulative amounts are computed in a stable order.
 *
 * <p>Everything here reads through SQL after {@code flush()}: the document service saves lines and status through JPA
 * and has not flushed them yet when it calls the port. Over-receipt is allowed (a supplier may deliver more).
 */
@Component
public class PurchaseDocumentListener implements TradeDocumentPort {

    private final NamedParameterJdbcTemplate jdbc;
    private final EntityManager em;
    private final PurchaseOrderRepository orders;
    private final PurchaseOrderLineRepository lineRepository;
    private final TradeLineFactRepository facts;
    private final TradeEvents events;
    private final Clock clock;

    public PurchaseDocumentListener(NamedParameterJdbcTemplate jdbc, EntityManager em, PurchaseOrderRepository orders,
                                    PurchaseOrderLineRepository lineRepository, TradeLineFactRepository facts,
                                    TradeEvents events, Clock clock) {
        this.jdbc = jdbc;
        this.em = em;
        this.orders = orders;
        this.lineRepository = lineRepository;
        this.facts = facts;
        this.events = events;
        this.clock = clock;
    }

    @Override
    public void beforeSave(StockDocument doc, List<StockDocumentLine> lines) {
        if (doc.getPurchaseOrderId() == null) {
            return;
        }
        if (!"PZ".equals(doc.getType())) {
            throw new ValidationException(OrderLineMatcher.TRADE_DOCUMENT_LINE_MISMATCH,
                    "A document of a purchase order must be a PZ");
        }
        OrderLineMatcher.assign(jdbc, "purchase_orders", "purchase_order_lines", doc.getPurchaseOrderId(),
                doc.getOwnerCompanyId(), lines);
    }

    @Override
    public void onPosted(StockDocument doc, List<StockDocumentLine> lines) {
        if (doc.getPurchaseOrderId() == null) {
            return;
        }
        em.flush();
        PurchaseOrder order = lock(doc);
        // a closed or cancelled order takes no more receipts: the whole posting rolls back
        if (!PurchaseOrder.SENT.equals(order.getStatus()) && !PurchaseOrder.PARTIALLY_RECEIVED.equals(order.getStatus())) {
            throw new ConflictException(PurchaseOrderService.PURCHASE_ORDER_INVALID_TRANSITION,
                    "Cannot receive an order in status " + order.getStatus());
        }
        List<PurchaseOrderLine> orderLines = lineRepository.findByOrderIdOrderByLineNo(order.getId());
        Map<UUID, PurchaseOrderLine> byId = new HashMap<>();
        orderLines.forEach(l -> byId.put(l.getId(), l));
        List<StockDocumentLine> mine = linked(lines);
        // what other posted documents received, so that this document's lines continue the cumulative sum
        Map<UUID, Long> running = new HashMap<>(received(order, doc.getId()));
        // what the non-reversed facts of the lines already hold (this document has written none yet)
        Map<UUID, BigDecimal> booked = new HashMap<>(bookedAmount(order));
        List<TradeLineFact> written = new ArrayList<>(mine.size());
        for (StockDocumentLine l : mine) {
            PurchaseOrderLine ol = byId.get(l.getOrderLineId());
            if (ol == null) {
                throw new IllegalStateException("Order line " + l.getOrderLineId() + " not found");
            }
            long after = running.getOrDefault(ol.getId(), 0L) + l.getQuantity();
            running.put(ol.getId(), after);
            TradeLineFact fact = new TradeLineFact();
            fact.setDocumentLineId(l.getId());
            fact.setKind(TradeLineFact.PURCHASE);
            fact.setCompanyId(doc.getOwnerCompanyId());
            fact.setOrderId(order.getId());
            fact.setOrderLineId(ol.getId());
            fact.setProductId(ol.getProductId());
            fact.setCounterpartyId(doc.getCounterpartyId());
            fact.setWarehouseId(doc.getWarehouseId());
            fact.setPostedAt(doc.getPostedAt());
            fact.setBaseQuantity(l.getQuantity());
            BigDecimal amount = amount(ol, after, booked.getOrDefault(ol.getId(), BigDecimal.ZERO.setScale(2)));
            booked.merge(ol.getId(), amount, BigDecimal::add);
            fact.setAmountNet(amount);
            fact.setCostNet(null);
            fact.setReversedAt(null);
            written.add(facts.save(fact));
        }
        refresh(order, orderLines, mine);
        events.directPurchaseReceived(doc, order.getNumber(), false, written);
    }

    @Override
    public void onReversed(StockDocument doc, List<StockDocumentLine> lines) {
        if (doc.getPurchaseOrderId() == null) {
            return;
        }
        em.flush();
        PurchaseOrder order = lock(doc);
        List<PurchaseOrderLine> orderLines = lineRepository.findByOrderIdOrderByLineNo(order.getId());
        List<StockDocumentLine> mine = linked(lines);
        List<TradeLineFact> reversed = new ArrayList<>(mine.size());
        for (TradeLineFact f : facts.findAllById(mine.stream().map(StockDocumentLine::getId).toList())) {
            if (f.getReversedAt() == null) {
                f.setReversedAt(doc.getCancelledAt() != null ? doc.getCancelledAt() : clock.instant());
                reversed.add(facts.save(f));
            }
        }
        refresh(order, orderLines, mine);
        events.directPurchaseReceived(doc, order.getNumber(), true, reversed);
    }

    /** Takes the order row; the last lock of the document transaction (see the class comment). */
    private PurchaseOrder lock(StockDocument doc) {
        return orders.lockByIdAndCompanyId(doc.getPurchaseOrderId(), doc.getOwnerCompanyId()).orElseThrow(
                () -> new IllegalStateException("Purchase order " + doc.getPurchaseOrderId() + " not found"));
    }

    /** Recomputes {@code received_base} of the touched order lines from POSTED documents, then the order status. */
    private void refresh(PurchaseOrder order, List<PurchaseOrderLine> orderLines, List<StockDocumentLine> touchedDocLines) {
        Set<UUID> touched = new LinkedHashSet<>();
        touchedDocLines.forEach(l -> touched.add(l.getOrderLineId()));
        Map<UUID, Long> received = received(order, null);
        for (PurchaseOrderLine ol : orderLines) {
            if (touched.contains(ol.getId())) {
                ol.setReceivedBase((int) Math.min(Integer.MAX_VALUE, received.getOrDefault(ol.getId(), 0L)));
            }
        }
        lineRepository.saveAll(orderLines);
        PurchaseOrderService.recompute(order, orderLines);
        order.setUpdatedAt(clock.instant());
        order.setUpdatedBy(Caller.actor());
        orders.save(order);
    }

    /** Σ base quantities per order line over the lines of POSTED documents of the order (optionally without one). */
    private Map<UUID, Long> received(PurchaseOrder order, UUID excludedDocument) {
        Map<UUID, Long> out = new HashMap<>();
        jdbc.query("""
                SELECT l.order_line_id, SUM(l.quantity) AS qty
                FROM stock_document_lines l JOIN stock_documents d ON d.id = l.document_id
                WHERE d.purchase_order_id = :order AND d.owner_company_id = :company AND d.status = 'POSTED'
                  AND l.order_line_id IS NOT NULL
                  AND (CAST(:excluded AS uuid) IS NULL OR d.id <> CAST(:excluded AS uuid))
                GROUP BY l.order_line_id
                """, new MapSqlParameterSource("order", order.getId()).addValue("company", order.getCompanyId())
                .addValue("excluded", excludedDocument), rs -> {
            out.put(rs.getObject("order_line_id", UUID.class), rs.getLong("qty"));
        });
        return out;
    }

    /** Σ amount_net of the non-reversed PURCHASE facts per order line of the order. */
    private Map<UUID, BigDecimal> bookedAmount(PurchaseOrder order) {
        Map<UUID, BigDecimal> out = new HashMap<>();
        jdbc.query("""
                SELECT order_line_id, SUM(amount_net) AS amount FROM trade_line_facts
                WHERE order_id = :order AND company_id = :company AND kind = 'PURCHASE' AND reversed_at IS NULL
                GROUP BY order_line_id
                """, new MapSqlParameterSource("order", order.getId()).addValue("company", order.getCompanyId()),
                rs -> {
            out.put(rs.getObject("order_line_id", UUID.class), rs.getBigDecimal("amount"));
        });
        return out;
    }

    /**
     * Value of a document line: {@code round2(net_price x cumAfter x quantity / base_quantity)} (the price is per line
     * unit, so {@code quantity / base_quantity} is the line-unit share of one base unit) less what the non-reversed
     * facts of the order line already hold, so the live facts always add up to the rounded value of the received
     * quantity. Not capped: over-received goods are valued at the order price.
     */
    static BigDecimal amount(PurchaseOrderLine line, long after, BigDecimal alreadyBooked) {
        BigDecimal price = line.getNetPrice();
        if (price == null || line.getBaseQuantity() <= 0) {
            return BigDecimal.ZERO.setScale(2);
        }
        BigDecimal target = price.multiply(BigDecimal.valueOf(after)).multiply(BigDecimal.valueOf(line.getQuantity()))
                .divide(BigDecimal.valueOf(line.getBaseQuantity()), 2, RoundingMode.HALF_EVEN);
        return target.subtract(alreadyBooked);
    }

    private static List<StockDocumentLine> linked(List<StockDocumentLine> lines) {
        return lines.stream().filter(l -> l.getOrderLineId() != null)
                .sorted(Comparator.comparingInt(StockDocumentLine::getLineNo)).toList();
    }
}
