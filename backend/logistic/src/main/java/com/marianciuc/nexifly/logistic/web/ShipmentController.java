package com.marianciuc.nexifly.logistic.web;

import com.marianciuc.nexifly.logistic.common.Roles;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.logistic.common.LogisticsErrors;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.ops.QuoteService;
import com.marianciuc.nexifly.logistic.ops.TrackingService;
import com.marianciuc.nexifly.logistic.shipment.ShipmentService;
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

    private final TrackingService tracking;
    private final QuoteService quotes;
    private final ShipmentService shipmentService;
    private final ShipmentRepository shipments;
    private final LogisticsProperties props;

    public ShipmentController(TrackingService tracking, QuoteService quotes, ShipmentService shipmentService,
                              ShipmentRepository shipments, LogisticsProperties props) {
        this.tracking = tracking;
        this.quotes = quotes;
        this.shipmentService = shipmentService;
        this.shipments = shipments;
        this.props = props;
    }

    /** Buyer/seller tracking keyed by orderId (`orders/purchase-queries.ts#useShipmentTrackingQuery`). */
    @GetMapping("/shipments/{orderId}/tracking")
    @PreAuthorize("isAuthenticated()")
    public TrackingDtos.ShipmentTracking tracking(@PathVariable UUID orderId) {
        return tracking.tracking(orderId);
    }

    /** Synchronous checkout quote for the orders service (vault 21 §7). */
    @PostMapping("/quotes")
    @PreAuthorize("isAuthenticated()")
    public Map<String, Object> quote(@RequestBody JsonNode body) {
        return quotes.quote(body);
    }

    /** Shipments of an order for its parties (status projection). */
    @GetMapping("/shipments")
    @PreAuthorize("isAuthenticated()")
    public List<Map<String, Object>> byOrder(@RequestParam UUID orderId) {
        UUID tenant = TenantContext.requireCompanyId();
        return shipments.findByOrderIdOrderByCreatedAt(orderId).stream()
                .filter(s -> visible(s, tenant))
                .map(s -> Map.<String, Object>of("shipmentId", s.getId(), "shipmentNumber", s.getNumber(),
                        "status", s.getStatus().name(), "warehouseId", String.valueOf(s.getWarehouseId()),
                        "poolDate", s.getPoolDate().toString()))
                .toList();
    }

    /** Warehouse readiness (vault 10 §4.1): AWAITING_READINESS → READY_FOR_PLANNING. */
    @PostMapping("/shipments/{shipmentId}/ready")
    @PreAuthorize("(" + Roles.WAREHOUSE + ") or (" + Roles.LOGISTICS + ")")
    public Map<String, Object> ready(@PathVariable UUID shipmentId) {
        UUID tenant = TenantContext.requireCompanyId();
        ShipmentEn s = shipments.findById(shipmentId).filter(x -> mayMarkReady(x, tenant))
                .orElseThrow(() -> LogisticsErrors.notFound("Shipment"));
        shipmentService.markReady(s);
        return Map.of("shipmentId", s.getId(), "status", s.getStatus().name());
    }

    /** Readiness by order (+ optional warehouse) — what the seller's fulfilment screen knows. */
    @PostMapping("/orders/{orderId}/ready")
    @PreAuthorize("(" + Roles.WAREHOUSE + ") or (" + Roles.LOGISTICS + ")")
    public List<Map<String, Object>> orderReady(@PathVariable UUID orderId,
                                                @RequestParam(required = false) UUID warehouseId) {
        UUID tenant = TenantContext.requireCompanyId();
        if (shipments.findByOrderIdOrderByCreatedAt(orderId).stream().noneMatch(s -> mayMarkReady(s, tenant))) {
            throw LogisticsErrors.notFound("Shipments of order " + orderId);
        }
        return shipmentService.markOrderReady(orderId, warehouseId).stream()
                .map(s -> Map.<String, Object>of("shipmentId", s.getId(), "status", s.getStatus().name())).toList();
    }

    /**
     * Readiness is the seller's warehouse decision (normally inventory's ShipmentReady event) or a carrier override;
     * the buyer sees the shipment but must not be able to declare it ready.
     */
    private boolean mayMarkReady(ShipmentEn s, UUID tenant) {
        return tenant.equals(s.getSellerCompanyId()) || tenant.equals(props.platformCarrierId());
    }

    private boolean visible(ShipmentEn s, UUID tenant) {
        return tenant.equals(s.getBuyerCompanyId()) || tenant.equals(s.getSellerCompanyId())
                || tenant.equals(props.platformCarrierId());
    }
}
