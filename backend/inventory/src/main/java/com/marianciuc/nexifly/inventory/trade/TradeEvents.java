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

/**
 * Events of direct sales and purchases, written through the outbox of {@link StockEvents} (topic
 * {@code inventory-events}). The payloads are maps, not HTTP DTOs: events are never returned to a client. They carry
 * no {@code orderId} and no seller company id, so that no marketplace projection can mistake them for an order.
 */
@Component
public class TradeEvents {

    public static final String DIRECT_SALE_ISSUED = "DirectSaleIssued";
    public static final String DIRECT_PURCHASE_RECEIVED = "DirectPurchaseReceived";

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

    private static String money(BigDecimal value, boolean negate) {
        if (value == null) {
            return null;
        }
        return (negate ? value.negate() : value).toPlainString();
    }
}
