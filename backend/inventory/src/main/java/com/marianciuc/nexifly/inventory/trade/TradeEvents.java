package com.marianciuc.nexifly.inventory.trade;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.marianciuc.nexifly.inventory.documents.StockDocument;
import com.marianciuc.nexifly.inventory.documents.StockEvents;
import com.marianciuc.nexifly.inventory.trade.sales.SalesOrder;
import com.marianciuc.nexifly.inventory.trade.sales.SalesOrderDelivery;
import com.marianciuc.nexifly.inventory.trade.sales.SalesOrderLine;

/**
 * Events of direct sales and purchases, written through the outbox of {@link StockEvents} (topic
 * {@code inventory-events}). The payloads are maps, not HTTP DTOs: events are never returned to a client. They carry
 * no {@code orderId} and no seller company id, so that no marketplace projection can mistake them for an order.
 */
@Component
public class TradeEvents {

    public static final String DIRECT_SALE_ISSUED = "DirectSaleIssued";
    public static final String DIRECT_PURCHASE_RECEIVED = "DirectPurchaseReceived";
    public static final String DIRECT_DELIVERY_REQUESTED = "DirectDeliveryRequested";
    public static final String DIRECT_DELIVERY_READY = "DirectDeliveryReady";
    public static final String DIRECT_DELIVERY_CANCELLED = "DirectDeliveryCancelled";
    private static final String SALES_ORDER = "SalesOrder";

    /**
     * What the order adds to a direct trade event: its number and the counterparty name as written on the order
     * ({@code cp_name}); for a purchase also the order date, the moment it was sent and the expected date.
     */
    public record OrderRef(String number, String counterpartyName, LocalDate orderDate, Instant sentAt,
                           LocalDate expectedDate) {

        public static OrderRef sale(String number, String counterpartyName) {
            return new OrderRef(number, counterpartyName, null, null, null);
        }

        public static OrderRef purchase(String number, String counterpartyName, LocalDate orderDate, Instant sentAt,
                                        LocalDate expectedDate) {
            return new OrderRef(number, counterpartyName, orderDate, sentAt, expectedDate);
        }
    }

    private final StockEvents events;

    public TradeEvents(StockEvents events) {
        this.events = events;
    }

    /**
     * {@code DirectSaleIssued} v1 of a posted WZ, or of its reversal ({@code reversal = true}: quantities, revenue and
     * cost are negated). Money is sent as plain decimal strings, as in the other stock events.
     */
    public void directSaleIssued(StockDocument doc, OrderRef order, boolean reversal, List<TradeLineFact> facts) {
        List<Map<String, Object>> lines = new ArrayList<>(facts.size());
        for (TradeLineFact f : facts) {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("productId", f.getProductId());
            line.put("quantity", reversal ? -f.getBaseQuantity() : f.getBaseQuantity());
            line.put("revenueNet", money(f.getAmountNet(), reversal));
            line.put("costNet", money(f.getCostNet(), reversal));
            lines.add(line);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("salesOrderId", doc.getSalesOrderId());
        payload.put("salesOrderNumber", order.number());
        payload.put("counterpartyId", doc.getCounterpartyId());
        payload.put("companyId", doc.getOwnerCompanyId());
        payload.put("counterpartyName", order.counterpartyName());
        payload.put("warehouseId", doc.getWarehouseId());
        payload.put("documentId", doc.getId());
        payload.put("documentNumber", doc.getNumber());
        payload.put("reversal", reversal);
        // a reversal event is stamped with the moment of the reversal
        java.time.Instant at = reversal && doc.getCancelledAt() != null ? doc.getCancelledAt() : doc.getPostedAt();
        payload.put("postedAt", at == null ? null : at.toString());
        payload.put("lines", lines);
        events.emit("StockDocument", doc.getId(), DIRECT_SALE_ISSUED, payload);
    }

    /**
     * {@code DirectPurchaseReceived} v1 of a posted PZ of a purchase order, or of its reversal (quantities and amounts
     * negated, {@code postedAt} = the moment of the reversal). Carries no {@code orderId} and no seller company id.
     */
    public void directPurchaseReceived(StockDocument doc, OrderRef order, boolean reversal,
                                       List<TradeLineFact> facts) {
        List<Map<String, Object>> lines = new ArrayList<>(facts.size());
        for (TradeLineFact f : facts) {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("productId", f.getProductId());
            line.put("quantity", reversal ? -f.getBaseQuantity() : f.getBaseQuantity());
            line.put("amountNet", money(f.getAmountNet(), reversal));
            lines.add(line);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("purchaseOrderId", doc.getPurchaseOrderId());
        payload.put("purchaseOrderNumber", order.number());
        payload.put("counterpartyId", doc.getCounterpartyId());
        payload.put("companyId", doc.getOwnerCompanyId());
        payload.put("counterpartyName", order.counterpartyName());
        payload.put("purchaseOrderDate", order.orderDate() == null ? null : order.orderDate().toString());
        payload.put("purchaseOrderSentAt", order.sentAt() == null ? null : order.sentAt().toString());
        payload.put("expectedDate", order.expectedDate() == null ? null : order.expectedDate().toString());
        payload.put("warehouseId", doc.getWarehouseId());
        payload.put("documentId", doc.getId());
        payload.put("documentNumber", doc.getNumber());
        payload.put("reversal", reversal);
        java.time.Instant at = reversal && doc.getCancelledAt() != null ? doc.getCancelledAt() : doc.getPostedAt();
        payload.put("postedAt", at == null ? null : at.toString());
        payload.put("lines", lines);
        events.emit("StockDocument", doc.getId(), DIRECT_PURCHASE_RECEIVED, payload);
    }

    /**
     * {@code DirectDeliveryRequested} v1: a confirmed order of the company that is carried by its own fleet (WS-6
     * §5.11). Aggregate = the sales order, key = {@code salesOrderId}, {@code tenantId} = the company. The lines are what
     * the order must deliver, in base units; the receiver is the order's counterparty name.
     */
    public void directDeliveryRequested(SalesOrder order, List<SalesOrderLine> orderLines) {
        SalesOrderDelivery d = order.getDelivery();
        List<Map<String, Object>> lines = new ArrayList<>(orderLines.size());
        for (SalesOrderLine l : orderLines) {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("productId", l.getProductId());
            line.put("quantity", l.getBaseQuantity());
            lines.add(line);
        }
        Map<String, Object> payload = deliveryRef(order);
        payload.put("warehouseId", order.getWarehouseId());
        payload.put("receiverName", order.getCpName());
        payload.put("street", d.getStreet());
        payload.put("postalCode", d.getPostalCode());
        payload.put("city", d.getCity());
        payload.put("lat", d.getLat());
        payload.put("lng", d.getLng());
        payload.put("date", d.getDate() == null ? null : d.getDate().toString());
        payload.put("windowFrom", d.getWindowFrom().toString());
        payload.put("windowTo", d.getWindowTo().toString());
        payload.put("note", d.getNote());
        payload.put("lines", lines);
        events.emit(SALES_ORDER, order.getId(), DIRECT_DELIVERY_REQUESTED, order.getCompanyId(), payload);
    }

    /** {@code DirectDeliveryReady} v1: the whole order is issued (WZ posted), the goods can leave. */
    public void directDeliveryReady(SalesOrder order) {
        Map<String, Object> payload = deliveryRef(order);
        payload.put("warehouseId", order.getWarehouseId());
        events.emit(SALES_ORDER, order.getId(), DIRECT_DELIVERY_READY, order.getCompanyId(), payload);
    }

    /** {@code DirectDeliveryCancelled} v1: the order was cancelled or switched to pickup before the goods were taken. */
    public void directDeliveryCancelled(SalesOrder order, String reason) {
        Map<String, Object> payload = deliveryRef(order);
        payload.put("reason", reason);
        events.emit(SALES_ORDER, order.getId(), DIRECT_DELIVERY_CANCELLED, order.getCompanyId(), payload);
    }

    private static Map<String, Object> deliveryRef(SalesOrder order) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("salesOrderId", order.getId());
        payload.put("number", order.getNumber());
        payload.put("companyId", order.getCompanyId());
        return payload;
    }

    private static String money(BigDecimal value, boolean negate) {
        if (value == null) {
            return null;
        }
        return (negate ? value.negate() : value).toPlainString();
    }
}
