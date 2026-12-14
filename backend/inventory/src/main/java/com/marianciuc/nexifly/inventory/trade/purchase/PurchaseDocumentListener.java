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
 * concurrent PZ of one order, so its received quantities are recomputed in a stable order.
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
        OrderLineMatcher.assign(jdbc, OrderLineMatcher.Side.PURCHASE, doc, lines);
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
        List<TradeLineFact> written = new ArrayList<>(mine.size());
        for (StockDocumentLine l : mine) {
            PurchaseOrderLine ol = byId.get(l.getOrderLineId());
            if (ol == null) {
                throw new IllegalStateException("Order line " + l.getOrderLineId() + " not found");
            }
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
            fact.setAmountNet(bookedGoods(l));
            fact.setCostNet(null);
            fact.setReversedAt(null);
            written.add(facts.save(fact));
        }
        refresh(order, orderLines, mine);
        events.directPurchaseReceived(doc, TradeEvents.OrderRef.purchase(order.getNumber(), order.getCpName(),
                order.getOrderDate(), order.getSentAt(), order.getExpectedDate()), false, written);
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
        events.directPurchaseReceived(doc, TradeEvents.OrderRef.purchase(order.getNumber(), order.getCpName(),
                order.getOrderDate(), order.getSentAt(), order.getExpectedDate()), true, reversed);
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

    /**
     * The goods value the PZ line booked: the {@code value} the document service computed for the line less the
     * additional (landed) costs allocated to it, i.e. {@code quantity x price} in grosze, or, for a line entered in
     * another unit, {@code enteredQuantity x enteredPrice}. It is the number the batch is valued with (before landed
     * costs), so a price a supervisor typed on the PZ is the price of the fact. Each line stands alone.
     */
    static BigDecimal bookedGoods(StockDocumentLine l) {
        BigDecimal value = l.getValue() == null ? BigDecimal.ZERO : l.getValue();
        BigDecimal allocated = l.getAllocated() == null ? BigDecimal.ZERO : l.getAllocated();
        return value.subtract(allocated).setScale(2, RoundingMode.HALF_EVEN);
    }

    private static List<StockDocumentLine> linked(List<StockDocumentLine> lines) {
        return lines.stream().filter(l -> l.getOrderLineId() != null)
                .sorted(Comparator.comparingInt(StockDocumentLine::getLineNo)).toList();
    }
}
