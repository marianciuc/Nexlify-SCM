package com.marianciuc.nexifly.logistic.api;

import com.marianciuc.nexifly.logistic.common.Roles;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.security.NexlifyClaims;
import com.marianciuc.nexifly.logistic.carrier.CarrierScopeResolver;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.ops.QuoteService;
import com.marianciuc.nexifly.logistic.ops.TrackingService;
import com.marianciuc.nexifly.logistic.shipment.OrderShipments;
import com.marianciuc.nexifly.logistic.web.dto.TrackingDtos;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Order-side endpoints: tracking (mapped path), shipment list, warehouse readiness, delivery quote. */
@RestController
@RequestMapping("/api/v1/logistics")
public class ShipmentController {

    private static final Set<String> INTERNAL_COST = Set.of("costSolo", "tariff", "margin", "consolidationDiscount");

    private final TrackingService tracking;
    private final QuoteService quotes;
    private final OrderShipments orderShipments;
    private final CarrierScopeResolver scopes;

    public ShipmentController(TrackingService tracking, QuoteService quotes, OrderShipments orderShipments,
                              CarrierScopeResolver scopes) {
        this.tracking = tracking;
        this.quotes = quotes;
        this.orderShipments = orderShipments;
        this.scopes = scopes;
    }

    /** Buyer/seller tracking keyed by orderId (`orders/purchase-queries.ts#useShipmentTrackingQuery`). */
    @GetMapping("/shipments/{orderId}/tracking")
    @PreAuthorize("isAuthenticated()")
    public TrackingDtos.ShipmentTracking tracking(@PathVariable UUID orderId) {
        return tracking.tracking(orderId);
    }

    /**
     * Synchronous checkout quote (vault 21 §7). rfq calls it with the user's token; orders calls it as
     * {@code SYSTEM_INTERNAL} because it ranks warehouses by {@code soloCostNet}. The platform's stand-alone cost
     * ({@code soloCostNet}), its split and the tariff parameters reveal the margin, so only the platform's logistics
     * staff and internal calls see them.
     */
    @PostMapping("/quotes")
    @PreAuthorize("isAuthenticated()")
    public Map<String, Object> quote(@RequestBody JsonNode body) {
        Map<String, Object> quote = quotes.quote(body);
        if (TenantContext.require().hasRole(NexlifyClaims.SYSTEM_ROLE) || scopes.isPlatformStaff()) {
            return quote;
        }
        Map<String, Object> open = new LinkedHashMap<>(quote);
        open.remove("soloCostNet");
        if (!(quote.get("breakdown") instanceof Map<?, ?> breakdown)) {
            return open;
        }
        Map<Object, Object> visible = new LinkedHashMap<>(breakdown);
        visible.keySet().removeAll(INTERNAL_COST);
        open.put("breakdown", visible);
        hideSellerInternals(open, visible);
        return open;
    }

    /** A seller's own-delivery quote shows another company the offer, not the seller's depot, matrix or route time. */
    private static void hideSellerInternals(Map<String, Object> open, Map<Object, Object> breakdown) {
        if (!(open.get("carrier") instanceof Map<?, ?> carrier) || !"SELLER".equals(carrier.get("mode"))
                || String.valueOf(carrier.get("companyId")).equals(String.valueOf(TenantContext.require().companyId()))) {
            return;
        }
        open.keySet().removeAll(Set.of("depot", "matrixSource", "quoteSource", "transitMinutes"));
        if (open.get("km") instanceof Number km) {
            open.put("km", (double) Math.round(km.doubleValue()));
        }
        breakdown.remove("totalMin");
        if (breakdown.get("distanceKm") instanceof Number km) {
            breakdown.put("distanceKm", (double) Math.round(km.doubleValue()));
        }
    }

    /** Shipments of an order for its parties (status projection). */
    @GetMapping("/shipments")
    @PreAuthorize("isAuthenticated()")
    public List<Map<String, Object>> byOrder(@RequestParam UUID orderId) {
        return orderShipments.visibleOfOrder(TenantContext.require(), orderId).stream()
                .map(s -> Map.<String, Object>of("shipmentId", s.getId(), "shipmentNumber", s.getNumber(),
                        "status", s.getStatus().name(), "warehouseId", String.valueOf(s.getWarehouseId()),
                        "poolDate", s.getPoolDate().toString()))
                .toList();
    }

    /** Warehouse readiness (vault 10 §4.1): AWAITING_READINESS → READY_FOR_PLANNING. */
    @PostMapping("/shipments/{shipmentId}/ready")
    @PreAuthorize("(" + Roles.WAREHOUSE + ") or (" + Roles.LOGISTICS + ")")
    public Map<String, Object> ready(@PathVariable UUID shipmentId) {
        ShipmentEn s = orderShipments.markReady(TenantContext.require(), shipmentId);
        return Map.of("shipmentId", s.getId(), "status", s.getStatus().name());
    }

    /** Readiness by order (+ optional warehouse) — what the seller's fulfilment screen knows. */
    @PostMapping("/orders/{orderId}/ready")
    @PreAuthorize("(" + Roles.WAREHOUSE + ") or (" + Roles.LOGISTICS + ")")
    public List<Map<String, Object>> orderReady(@PathVariable UUID orderId,
                                                @RequestParam(required = false) UUID warehouseId) {
        return orderShipments.markOrderReady(TenantContext.require(), orderId, warehouseId).stream()
                .map(s -> Map.<String, Object>of("shipmentId", s.getId(), "status", s.getStatus().name())).toList();
    }
}
