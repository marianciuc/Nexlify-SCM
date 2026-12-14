package com.marianciuc.nexifly.orders.sourcing;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.marianciuc.nexifly.commons.http.InternalRestClients;
import com.marianciuc.nexifly.orders.config.OrdersProperties;
import com.marianciuc.nexifly.orders.support.Json;

import tools.jackson.databind.JsonNode;

/** REST adapter: inventory {@code POST /api/v1/catalog/pricing/quote} (timeout as the other sync calls, 2 s). */
@Component
public class InventorySourcingCatalog implements SourcingCatalog {

    private static final Logger log = LoggerFactory.getLogger(InventorySourcingCatalog.class);

    private final RestClient http;

    public InventorySourcingCatalog(InternalRestClients clients, OrdersProperties props) {
        this.http = clients.forService(props.inventoryUrl());
    }

    @Override
    public Map<UUID, List<Candidate>> options(List<Line> lines, Double lat, Double lon) {
        Map<UUID, List<Candidate>> out = new LinkedHashMap<>();
        if (lines.isEmpty()) return out;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("lines", lines.stream().map(l -> Map.of("offerId", l.offerId(), "qty", l.qty())).toList());
        if (lat != null && lon != null) body.put("dropOff", Map.of("lat", lat, "lon", lon));
        JsonNode r;
        try {
            r = http.post().uri("/api/v1/catalog/pricing/quote").body(body).retrieve().body(JsonNode.class);
        } catch (RuntimeException e) {
            log.info("inventory sourcing unavailable, reserving by ADR-012: {}", e.getMessage());
            return out;
        }
        if (r == null) return out;
        for (JsonNode s : r.path("sellers")) {
            UUID seller = Json.uuid(s, "sellerCompanyId");
            if (seller == null) continue;
            List<Candidate> candidates = new ArrayList<>();
            for (JsonNode o : s.path("sourcingOptions")) {
                List<Warehouse> whs = new ArrayList<>();
                for (JsonNode w : o.path("warehouses")) {
                    JsonNode d = w.path("distanceKm");
                    whs.add(new Warehouse(Json.str(w, "warehouseId"), str(w, "code"), str(w, "name"),
                            d.isNumber() ? d.asDouble() : null));
                }
                List<Allocation> alloc = new ArrayList<>();
                for (JsonNode a : o.path("allocation")) {
                    alloc.add(new Allocation(Json.str(a, "warehouseId"), Json.str(a, "offerId"), Json.integer(a, "qty", 0)));
                }
                if (!whs.isEmpty() && !alloc.isEmpty()) {
                    candidates.add(new Candidate(Json.integer(o, "rank", candidates.size() + 1), whs, alloc));
                }
            }
            out.put(seller, candidates);
        }
        return out;
    }

    private static String str(JsonNode n, String f) {
        String v = Json.str(n, f);
        return v == null ? "" : v;
    }
}
