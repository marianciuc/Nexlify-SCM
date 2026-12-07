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
import com.marianciuc.nexifly.inventory.documents.StockDocumentLine;

/**
 * The check shared by the sales and the purchase listener on a draft save: every line of a linked document must name a
 * line of the document's own order (of the same company) and the product of that line; a line without an order line
 * id takes the ONLY line of its product. Quantities are not compared here.
 */
public final class OrderLineMatcher {

    public static final String TRADE_DOCUMENT_LINE_MISMATCH = "TRADE_DOCUMENT_LINE_MISMATCH";
    public static final String TRADE_DOCUMENT_PRODUCT_NOT_IN_ORDER = "TRADE_DOCUMENT_PRODUCT_NOT_IN_ORDER";

    private OrderLineMatcher() {
    }

    /**
     * @param orderTable the orders table ({@code sales_orders} / {@code purchase_orders}); a constant of the caller
     * @param lineTable  its lines table
     */
    public static void assign(NamedParameterJdbcTemplate jdbc, String orderTable, String lineTable, UUID orderId,
                              UUID company, List<StockDocumentLine> lines) {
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
