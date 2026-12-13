package com.marianciuc.nexifly.orders.order;

import static com.marianciuc.nexifly.orders.web.Views.money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.entity.DisputeEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderAllocationEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderInvoiceEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderLineEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderShipmentEn;
import com.marianciuc.nexifly.orders.repository.DisputeRepository;
import com.marianciuc.nexifly.orders.repository.OrderInvoiceRepository;
import com.marianciuc.nexifly.orders.repository.OrderShipmentRepository;
import com.marianciuc.nexifly.orders.web.Views;

/** Builds the buyer ({@code PurchaseOrder}) and seller ({@code SalesOrder}) projections of one order. */
@Component
public class OrderViewMapper {

    private final OrderInvoiceRepository invoices;
    private final OrderShipmentRepository shipments;
    private final DisputeRepository disputes;

    public OrderViewMapper(OrderInvoiceRepository invoices, OrderShipmentRepository shipments,
                           DisputeRepository disputes) {
        this.invoices = invoices;
        this.shipments = shipments;
        this.disputes = disputes;
    }

    public Views.PurchaseOrder purchase(OrderEn o) {
        return purchase(o, parts(o));
    }

    /** A list page: invoices, shipments and disputes of all orders in three queries (no N+1 per order). */
    public List<Views.PurchaseOrder> purchaseAll(List<OrderEn> page) {
        Bulk b = bulk(page);
        return page.stream().map(o -> purchase(o, b.parts(o))).toList();
    }

    /** Seller list page, same bulk loading as {@link #purchaseAll}. */
    public List<Views.SalesOrder> salesAll(List<OrderEn> page) {
        Bulk b = bulk(page);
        return page.stream().map(o -> sales(o, b.parts(o))).toList();
    }

    private Views.PurchaseOrder purchase(OrderEn o, Parts p) {
        return new Views.PurchaseOrder(o.getId().toString(), o.getOrderNumber(), group(o), o.getStatus().name(),
                o.isRiskReview(), seller(o), o.getPlacedAt(), o.getPlacedBy(), location(o), window(o),
                o.getLines().stream().map(OrderViewMapper::line).toList(), money(o.getGoodsNet()),
                money(o.getDeliveryPriceNet()), money(o.getVatAmount()), money(o.getTotalGross()),
                money(o.getPaidGross()), o.getPaymentDueAt(), p.invoices, history(o), p.shipment, p.dispute,
                cancelReason(o), o.getStatus() == OrderStatus.PAYMENT_FAILED ? o.getPaymentFailure() : null,
                importFlags(o), Views.Delivery.of(o.getDeliveryMode(), o.getSellerName()));
    }

    private static List<String> importFlags(OrderEn o) {
        if (o.getStatus() != OrderStatus.DRAFT || o.getImportFlags() == null || o.getImportFlags().isBlank()) return null;
        return List.of(o.getImportFlags().split(","));
    }

    public Views.SalesOrder sales(OrderEn o) {
        return sales(o, parts(o));
    }

    private Views.SalesOrder sales(OrderEn o, Parts p) {
        String stage = stage(o, p.rawShipments);
        boolean riskOrCancelled = "risk".equals(stage) || "cancelled".equals(stage);
        Optional<OrderShipmentEn> trip = p.rawShipments.stream().filter(s -> s.getTripNumber() != null).findFirst();
        Views.DisputeClaim claim = null;
        Views.SellerDisputeResponse response = null;
        if (p.rawDispute != null) {
            DisputeEn d = p.rawDispute;
            OrderLineEn claimLine = o.getLines().stream().filter(l -> l.getOfferId().equals(d.getOfferId())).findFirst()
                    .orElse(o.getLines().isEmpty() ? null : o.getLines().getLast());
            claim = new Views.DisputeClaim(claimLine == null ? "" : claimLine.getProductName(), d.getQuantity(),
                    claimLine == null ? "szt." : claimLine.getUnit(), money(d.getClaimGross()), d.getDescription(),
                    p.rawShipments.stream().map(OrderShipmentEn::getPodId).filter(x -> x != null).findFirst().orElse(""));
            if (d.getSellerPosition() != null) {
                response = new Views.SellerDisputeResponse(d.getSellerPosition(),
                        d.getSellerComment() == null ? "" : d.getSellerComment(),
                        java.util.Collections.nCopies(d.getSellerAttachments(), "attachment"), d.getSellerRespondedAt());
            }
        }
        Views.SellerCancel sellerCancel = "SELLER".equals(o.getCancelledBy())
                ? new Views.SellerCancel(o.getCancelReason(), o.getCancelMessage() == null ? "" : o.getCancelMessage(),
                o.getCancelledAt())
                : null;
        return new Views.SalesOrder(o.getId().toString(), o.getOrderNumber(), group(o), o.getStatus().name(),
                o.isRiskReview(), seller(o), o.getPlacedAt(), o.getPlacedBy(), location(o), window(o),
                o.getLines().stream().map(l -> salesLine(o, l)).toList(), money(o.getGoodsNet()),
                money(o.getDeliveryPriceNet()), money(o.getVatAmount()), money(o.getTotalGross()),
                money(o.getPaidGross()), o.getPaymentDueAt(), p.invoices, history(o), p.shipment, p.dispute,
                cancelReason(o), o.getStatus() == OrderStatus.PAYMENT_FAILED ? o.getPaymentFailure() : null,
                new Views.SalesBuyer(o.getBuyerName(), o.getBuyerLegalName().isBlank() ? o.getBuyerName() : o.getBuyerLegalName(),
                        o.getBuyerNip(), o.getBuyerAddress()),
                stage, riskOrCancelled ? null : readyBy(o),
                riskOrCancelled || "new".equals(stage) ? null : trip.map(OrderShipmentEn::getTripNumber).orElse(null),
                null, commissionPct(o), null, claim, response, sellerCancel,
                Views.Delivery.of(o.getDeliveryMode(), o.getSellerName()));
    }

    /** Seller stage (frontend sales-fixtures stageOf): derived from status and warehouse progress. */
    static String stage(OrderEn o, List<OrderShipmentEn> ships) {
        OrderStatus s = o.getStatus();
        if (o.isRiskReview() && (s == OrderStatus.DRAFT || s == OrderStatus.SUBMITTED)) return "risk";
        return switch (s) {
            case DRAFT, SUBMITTED, RESERVED, AWAITING_PAYMENT, PAYMENT_FAILED -> "new";
            case PAID, IN_PROCESSING -> ships.stream().anyMatch(x -> OrderShipmentEn.PLANNED.equals(x.getStatus()))
                    ? "ready" : "toPick";
            case SHIPPED -> "shipped";
            case DELIVERED -> "delivered";
            case COMPLETED -> "completed";
            case DISPUTED -> "disputed";
            case CANCELLED, CANCELLED_OUT_OF_STOCK -> "cancelled";
        };
    }

    // ------------------------------------------------------------------------------------------ parts

    private record Parts(List<Views.OrderInvoiceRef> invoices, Views.Shipment shipment, Views.PurchaseDispute dispute,
                         List<OrderShipmentEn> rawShipments, DisputeEn rawDispute) {
    }

    private Parts parts(OrderEn o) {
        return parts(invoices.findByOrderIdOrderByKindAsc(o.getId()), shipments.findByOrderId(o.getId()),
                disputes.findByOrderId(o.getId()).orElse(null));
    }

    private record Bulk(Map<UUID, List<OrderInvoiceEn>> invoices, Map<UUID, List<OrderShipmentEn>> shipments,
                        Map<UUID, DisputeEn> disputes) {

        Parts parts(OrderEn o) {
            return OrderViewMapper.parts(invoices.getOrDefault(o.getId(), List.of()),
                    shipments.getOrDefault(o.getId(), List.of()), disputes.get(o.getId()));
        }
    }

    private Bulk bulk(List<OrderEn> page) {
        if (page.isEmpty()) return new Bulk(Map.of(), Map.of(), Map.of());
        List<UUID> ids = page.stream().map(OrderEn::getId).toList();
        return new Bulk(
                invoices.findByOrderIdInOrderByKindAsc(ids).stream()
                        .collect(Collectors.groupingBy(OrderInvoiceEn::getOrderId)),
                shipments.findByOrderIdIn(ids).stream().collect(Collectors.groupingBy(OrderShipmentEn::getOrderId)),
                disputes.findByOrderIdIn(ids).stream().collect(Collectors.toMap(DisputeEn::getOrderId, d -> d, (a, b) -> a)));
    }

    private static Parts parts(List<OrderInvoiceEn> invoiceRows, List<OrderShipmentEn> ships, DisputeEn d) {
        List<Views.OrderInvoiceRef> inv = invoiceRows.stream()
                .map(i -> new Views.OrderInvoiceRef(i.getInvoiceId().toString(), i.getNumber(), i.getKind(),
                        money(i.getGross()), money(i.getPaid()), i.getStatus()))
                .toList();
        Views.Shipment shipment = ships.stream()
                .filter(s -> !OrderShipmentEn.CANCELLED.equals(s.getStatus()))
                .max(Comparator.comparing(s -> s.getDeliveredAt() == null ? Instant.EPOCH : s.getDeliveredAt()))
                .map(s -> new Views.Shipment(s.getShipmentNumber(), s.getTripNumber() == null ? "" : s.getTripNumber(),
                        s.getDriverName() == null ? "" : s.getDriverName(), s.getDeliveredAt(), s.getReceivedBy()))
                .orElse(null);
        Views.PurchaseDispute dispute = d == null ? null : new Views.PurchaseDispute(d.getNumber(), d.getStatus(),
                d.getReason(), d.getOpenedAt(), d.getOfferId(), d.getQuantity(), d.getDescription(),
                money(d.getClaimGross()));
        return new Parts(inv, shipment, dispute, ships, d);
    }

    private static String group(OrderEn o) {
        return o.getCheckoutGroupId() == null ? o.getId().toString() : o.getCheckoutGroupId().toString();
    }

    private static Views.Seller seller(OrderEn o) {
        return new Views.Seller(o.getSellerCompanyId().toString(), o.getSellerName(), o.getSellerCity(),
                o.getSellerNip(), o.getSellerScore());
    }

    private static Views.DeliveryLocation location(OrderEn o) {
        return new Views.DeliveryLocation(o.getDeliveryLocationId(), o.getLocationName(), o.getLocationAddress(),
                o.getLocationCity(), o.isLocationHasGeo());
    }

    private static Views.Window window(OrderEn o) {
        return new Views.Window(o.getDeliveryWindowFrom(), o.getDeliveryWindowTo());
    }

    private static Views.PurchaseOrderLine line(OrderLineEn l) {
        return new Views.PurchaseOrderLine(l.getOfferId(), l.getMasterProductId(), l.getProductName(), l.getGtin(),
                l.getQuantity(), l.getUnit(), money(l.getUnitPriceNet()), l.getPriceSource(), money(l.getLineNet()));
    }

    private static Views.SalesOrderLine salesLine(OrderEn o, OrderLineEn l) {
        String unitCost = l.getUnitCostEstimate() == null ? money(BigDecimal.ZERO) : money(l.getUnitCostEstimate());
        List<Views.BatchAllocation> allocations = o.getAllocations().stream()
                .filter(a -> a.getOfferId().equals(l.getOfferId()))
                .map((OrderAllocationEn a) -> new Views.BatchAllocation(a.getBatchNumber() == null ? "" : a.getBatchNumber(),
                        a.getQuantity().setScale(0, RoundingMode.HALF_UP).intValue(), unitCost))
                .toList();
        return new Views.SalesOrderLine(l.getOfferId(), l.getMasterProductId(), l.getProductName(), l.getGtin(),
                l.getQuantity(), l.getUnit(), money(l.getUnitPriceNet()), l.getPriceSource(), money(l.getLineNet()),
                allocations);
    }

    private static List<Views.OrderHistoryEntry> history(OrderEn o) {
        return o.getHistory().stream()
                .sorted(Comparator.comparing(h -> h.getChangedAt()))
                .map(h -> new Views.OrderHistoryEntry(h.getToStatus().name(), h.getChangedAt(), h.getNote()))
                .toList();
    }

    private static String cancelReason(OrderEn o) {
        return o.getStatus().isCancelled() ? o.getCancelReason() : null;
    }

    /** Cut-off 14:00 the day before the delivery window. */
    private static Instant readyBy(OrderEn o) {
        ZonedDateTime start = o.getDeliveryWindowFrom().atZone(NexlifyTime.ZONE);
        return start.minusDays(1).with(LocalTime.of(14, 0)).toInstant();
    }

    private static double commissionPct(OrderEn o) {
        return o.getLines().stream().map(OrderLineEn::getCommissionRatePct).findFirst()
                .orElse(new BigDecimal("3")).doubleValue();
    }
}
