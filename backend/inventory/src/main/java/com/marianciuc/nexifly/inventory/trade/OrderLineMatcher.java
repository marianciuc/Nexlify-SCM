package com.marianciuc.nexifly.inventory.trade;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.documents.StockDocument;
import com.marianciuc.nexifly.inventory.documents.StockDocumentLine;

/**
 * The check shared by the sales and the purchase listener on a draft save: every line of a linked document must name a
 * line of the document's own order (of the same company) and the product of that line; a line without an order line
 * id takes the ONLY line of its product. Quantities are not compared here.
 */
public final class OrderLineMatcher {

    public static final String TRADE_DOCUMENT_LINE_MISMATCH = "TRADE_DOCUMENT_LINE_MISMATCH";
    public static final String TRADE_DOCUMENT_PRODUCT_NOT_IN_ORDER = "TRADE_DOCUMENT_PRODUCT_NOT_IN_ORDER";

    /** The two kinds of linked document; the table names are fixed here, never supplied by a caller. */
    public enum Side {
        SALES("sales_orders", "sales_order_lines", "WZ", "A document of a sales order must be a WZ"),
        PURCHASE("purchase_orders", "purchase_order_lines", "PZ", "A document of a purchase order must be a PZ");

        private final String orderTable;
        private final String lineTable;
        private final String documentType;
        private final String wrongType;

        Side(String orderTable, String lineTable, String documentType, String wrongType) {
            this.orderTable = orderTable;
            this.lineTable = lineTable;
            this.documentType = documentType;
            this.wrongType = wrongType;
        }

        UUID orderId(StockDocument doc) {
            return this == SALES ? doc.getSalesOrderId() : doc.getPurchaseOrderId();
        }
    }

    private OrderLineMatcher() {
    }

    /**
     * Does nothing for a document without a link of this side. Otherwise the document must be of the side's type
     * (WZ / PZ) and its lines are matched to the lines of its own order.
     */
    public static void assign(NamedParameterJdbcTemplate jdbc, Side side, StockDocument doc,
                              List<StockDocumentLine> lines) {
        UUID orderId = side.orderId(doc);
        if (orderId == null) {
            return;
        }
        if (!side.documentType.equals(doc.getType())) {
            throw new ValidationException(TRADE_DOCUMENT_LINE_MISMATCH, side.wrongType);
        }
        UUID company = doc.getOwnerCompanyId();
        String orderTable = side.orderTable;
        // the warehouse of an order document is the order's: a save or a post naming another one is refused
        UUID orderWarehouse = jdbc.query("SELECT warehouse_id FROM " + orderTable
                        + " WHERE id = :order AND company_id = :company",
                new MapSqlParameterSource("order", orderId).addValue("company", company),
                rs -> rs.next() ? rs.getObject("warehouse_id", UUID.class) : null);
        if (orderWarehouse != null && !orderWarehouse.equals(doc.getWarehouseId())) {
            throw new ValidationException(TRADE_DOCUMENT_LINE_MISMATCH,
                    "The warehouse of the document must be the warehouse of its order");
        }
        String lineTable = side.lineTable;
        Map<UUID, UUID> productOfLine = new LinkedHashMap<>();
        Map<UUID, List<UUID>> byProduct = new HashMap<>();
        jdbc.query("SELECT l.id, l.product_id FROM " + lineTable + " l JOIN " + orderTable
                + " o ON o.id = l.order_id WHERE l.order_id = :order AND o.company_id = :company ORDER BY l.line_no",
                new MapSqlParameterSource("order", orderId).addValue("company", company), rs -> {
            UUID id = rs.getObject("id", UUID.class);
            UUID product = rs.getObject("product_id", UUID.class);
            productOfLine.put(id, product);
            byProduct.computeIfAbsent(product, k -> new ArrayList<>()).add(id);
        });
        for (StockDocumentLine l : lines) {
            UUID product = l.getOfferId() != null ? l.getOfferId() : Ids.uuidOrNull(l.getRequestedProductId());
            UUID orderLine = l.getOrderLineId();
            if (orderLine != null) {
                if (!productOfLine.containsKey(orderLine)) {
                    throw new ValidationException(TRADE_DOCUMENT_LINE_MISMATCH,
                            "Line " + l.getLineNo() + " does not belong to the order of the document");
                }
                if (product != null && !product.equals(productOfLine.get(orderLine))) {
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
}
