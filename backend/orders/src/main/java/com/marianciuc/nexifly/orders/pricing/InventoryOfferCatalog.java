package com.marianciuc.nexifly.orders.pricing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.http.InternalRestClients;
import com.marianciuc.nexifly.orders.config.OrdersProperties;
import com.marianciuc.nexifly.orders.support.Json;

import tools.jackson.databind.JsonNode;

/**
 * Sync price lookup in inventory (contract: docs/contracts/events/inventory-commands.md "Synchronous pricing
 * call"). Timeout 2 s; failure → 503 DEPENDENCY_UNAVAILABLE (the price is never taken from the client).
 * Always called as {@code SYSTEM_INTERNAL} (note 33 §7 / note 35 §12: the cost snapshot {@code unitCostEstimate} is
 * returned only to svc-orders, never to the buyer whose JWT would otherwise be propagated); buyer agreements are
 * applied by orders, so inventory needs no buyer identity here.
 */
@Component
public class InventoryOfferCatalog implements OfferCatalog {

    private static final Logger log = LoggerFactory.getLogger(InventoryOfferCatalog.class);

    private final RestClient http;

    public InventoryOfferCatalog(InternalRestClients clients, OrdersProperties props) {
        this.http = clients.forServiceAsSystem(props.inventoryUrl());
    }

    @Override
    public Map<String, OfferInfo> findOffers(Collection<String> offerIds, UUID buyerCompanyId) {
        Map<String, OfferInfo> result = new LinkedHashMap<>();
        if (offerIds.isEmpty()) return result;
        JsonNode body;
        try {
            body = http.get().uri(u -> u.path("/api/v1/catalog/offers").queryParam("ids", String.join(",", offerIds)).build())
                    .retrieve().body(JsonNode.class);
        } catch (RestClientException e) {
            log.warn("inventory offer lookup failed: {}", e.getMessage());
            throw new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                    "Inventory pricing is unavailable");
        }
        JsonNode items = body == null ? null : body.has("content") ? body.path("content") : body;
        if (items == null) return result;
        for (JsonNode n : items) {
            OfferInfo offer = parse(n, buyerCompanyId);
            if (offer != null) result.put(offer.id(), offer);
        }
        return result;
    }

    private OfferInfo parse(JsonNode n, UUID buyerCompanyId) {
        String id = Json.str(n, "id");
        JsonNode seller = n.path("seller");
        UUID sellerId = Json.uuid(seller, "id") != null ? Json.uuid(seller, "id") : Json.uuid(n, "sellerCompanyId");
        if (id == null || sellerId == null) return null;
        List<OfferInfo.Tier> tiers = new ArrayList<>();
        for (JsonNode t : n.path("tiers")) {
            tiers.add(new OfferInfo.Tier(Json.integer(t, "minQty", 1), new BigDecimal(t.path("unitPrice").asString())));
        }
        if (tiers.isEmpty() && Json.money(n, "unitPrice") != null) {
            tiers.add(new OfferInfo.Tier(1, Json.money(n, "unitPrice")));
        }
        String masterProductId = Json.str(n, "masterProductId") == null ? "" : Json.str(n, "masterProductId");
        String name = Json.str(n, "productName");
        String gtin = Json.str(n, "gtin");
        if (name == null && !masterProductId.isEmpty()) {
            try {
                JsonNode mp = http.get().uri("/api/v1/catalog/master-products/{id}", masterProductId)
                        .retrieve().body(JsonNode.class);
                if (mp != null) {
                    name = Json.str(mp, "name");
                    if (gtin == null) gtin = Json.str(mp, "gtin");
                }
            } catch (RestClientException e) {
                log.warn("master product {} lookup failed: {}", masterProductId, e.getMessage());
            }
        }
        String deliveryFrom = Json.str(n, "deliveryFrom");
        return new OfferInfo(id, masterProductId, sellerId,
                str(seller, "name"), str(seller, "city"), str(seller, "nip"), Json.integer(seller, "score", 0),
                Json.str(n, "status") == null ? "ACTIVE" : Json.str(n, "status"), tiers,
                Json.str(n, "priceSource"), Json.integer(n, "moq", 1), Math.max(1, Json.integer(n, "step", 1)),
                Json.str(n, "unit") == null ? "szt." : Json.str(n, "unit"),
                deliveryFrom == null ? null : LocalDate.parse(deliveryFrom.substring(0, 10)),
                Json.has(n, "weightKg") ? n.path("weightKg").asDouble() : 0,
                name == null ? id : name, gtin == null ? "" : gtin,
                Json.has(n, "vatRate") ? new BigDecimal(n.path("vatRate").asString()) : null,
                Json.has(n, "commissionRatePct") ? new BigDecimal(n.path("commissionRatePct").asString()) : null,
                Json.money(n, "unitCostEstimate"), Json.str(n, "warehouseId"), Json.str(n, "categoryId"));
    }

    private static String str(JsonNode n, String field) {
        String v = Json.str(n, field);
        return v == null ? "" : v;
    }
}
