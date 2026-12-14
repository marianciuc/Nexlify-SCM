package com.marianciuc.nexifly.inventory.sourcing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.marianciuc.nexifly.commons.http.InternalRestClients;

import tools.jackson.databind.JsonNode;

/** REST adapter to orders (caller's JWT propagated: the buyer's agreements and locations apply). */
@Component
public class OrdersDeliveryComparison implements DeliveryComparison {

    private static final Logger log = LoggerFactory.getLogger(OrdersDeliveryComparison.class);

    private final RestClient http;

    public OrdersDeliveryComparison(InternalRestClients clients,
                                    @Value("${inventory.orders-url:http://localhost:8082}") String ordersUrl) {
        this.http = clients.forService(ordersUrl);
    }

    @Override
    public Map<String, Quote> compare(String dropOffLocationId, List<Line> lines) {
        Map<String, Quote> out = new LinkedHashMap<>();
        if (lines.isEmpty()) return out;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("locationId", dropOffLocationId);
        body.put("lines", lines.stream().map(l -> Map.of("offerId", l.offerId(), "qty", l.qty())).toList());
        JsonNode r;
        try {
            r = http.post().uri("/api/v1/orders/cart/offer-comparison").body(body).retrieve().body(JsonNode.class);
        } catch (RuntimeException e) {
            log.info("orders offer comparison unavailable, ranking without delivery: {}", e.getMessage());
            return out;
        }
        if (r == null) return out;
        for (JsonNode q : r.path("quotes")) {
            String offerId = text(q, "offerId");
            if (offerId == null) continue;
            String eta = text(q, "earliestDeliveryDate");
            out.put(offerId, new Quote(offerId, decimal(q, "unitPriceNet"), text(q, "priceSource"),
                    decimal(q, "deliveryPriceNet"), q.path("fallback").asBoolean(false),
                    eta == null || eta.length() < 10 ? null : LocalDate.parse(eta.substring(0, 10)), text(q, "error")));
        }
        return out;
    }

    private static String text(JsonNode n, String f) {
        JsonNode v = n.path(f);
        return v.isMissingNode() || v.isNull() ? null : v.asString();
    }

    private static BigDecimal decimal(JsonNode n, String f) {
        String v = text(n, f);
        try {
            return v == null || v.isBlank() ? null : new BigDecimal(v);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
