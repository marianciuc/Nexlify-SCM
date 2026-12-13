package com.marianciuc.nexifly.logistic.shipment;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.logistic.access.ShipmentAccess;
import com.marianciuc.nexifly.logistic.common.LogisticsErrors;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Order-side view of shipments: what a party or the carrier of a shipment may see and declare ready. */
@Service
public class OrderShipments {

    private final ShipmentRepository shipments;
    private final ShipmentService shipmentService;

    public OrderShipments(ShipmentRepository shipments, ShipmentService shipmentService) {
        this.shipments = shipments;
        this.shipmentService = shipmentService;
    }

    @Transactional(readOnly = true)
    public List<ShipmentEn> visibleOfOrder(CurrentUser user, UUID orderId) {
        return shipments.findByOrderIdOrderByCreatedAt(orderId).stream()
                .filter(s -> ShipmentAccess.party(user, s) || ShipmentAccess.carrier(user, s)).toList();
    }

    @Transactional
    public ShipmentEn markReady(CurrentUser user, UUID shipmentId) {
        ShipmentEn s = shipments.findById(shipmentId).filter(x -> mayMarkReady(user, x))
                .orElseThrow(() -> LogisticsErrors.notFound("Shipment"));
        if (s.getKind() == ShipmentKind.DIRECT) {
            // WS-6 §5.11: ready only once the sales order is ISSUED (WZ), which inventory signals by DirectDeliveryReady
            throw LogisticsErrors.conflict("SHIPMENT_INVALID_TRANSITION",
                    s.getNumber() + ": a direct sale is ready when its WZ is issued");
        }
        shipmentService.markReady(s);
        return s;
    }

    /** 404 when the order has no shipment of the caller; otherwise only the caller's shipments change. */
    @Transactional
    public List<ShipmentEn> markOrderReady(CurrentUser user, UUID orderId, UUID warehouseId) {
        List<ShipmentEn> own = shipments.findByOrderIdOrderByCreatedAt(orderId).stream()
                .filter(s -> s.getKind() != ShipmentKind.DIRECT && mayMarkReady(user, s)).toList();
        if (own.isEmpty()) {
            throw LogisticsErrors.notFound("Shipment");
        }
        List<ShipmentEn> ready = own.stream()
                .filter(s -> warehouseId == null || warehouseId.equals(s.getWarehouseId())).toList();
        ready.forEach(shipmentService::markReady);
        return ready;
    }

    /**
     * Readiness is the seller's warehouse decision (normally inventory's ShipmentReady event) or an override by the
     * carrier of the shipment; the buyer sees the shipment but must not be able to declare it ready.
     */
    private static boolean mayMarkReady(CurrentUser user, ShipmentEn s) {
        return ShipmentAccess.seller(user, s) || ShipmentAccess.carrier(user, s);
    }
}
