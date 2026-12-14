package com.marianciuc.nexifly.orders.saga;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.commons.money.Money;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.orders.pricing.PricingService;
import com.marianciuc.nexifly.orders.support.Topics;
import com.marianciuc.nexifly.orders.domain.entity.DeliveryModes;
import com.marianciuc.nexifly.orders.domain.entity.DisputeEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderAllocationEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderLineEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderShipmentEn;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every message orders produces, written through the platform-commons outbox in the caller's transaction.
 * Payload schemas: {@code docs/contracts/events/*.md} (vault note 06 §4). Key = aggregateId = orderId.
 */
@Component
public class SagaMessages {

    static final String AGGREGATE = "Order";

    private final OutboxWriter outbox;
    private final Clock clock;
    private final JsonMapper json;

    public SagaMessages(OutboxWriter outbox, Clock clock, JsonMapper json) {
        this.outbox = outbox;
        this.clock = clock;
        this.json = json;
    }

    // ------------------------------------------------------------------------------------ order-events

    public void orderSubmitted(OrderEn o) {
        Map<String, Object> p = base(o);
        p.put("buyerName", o.getBuyerLegalName() != null && !o.getBuyerLegalName().isBlank() ? o.getBuyerLegalName() : o.getBuyerName());
        p.put("sellerName", o.getSellerName());
        p.put("deliveryCity", o.getLocationCity());
        p.put("checkoutGroupId", o.getCheckoutGroupId());
        p.put("source", o.getSource());
        p.put("lines", o.getLines().stream().map(SagaMessages::line).toList());
        p.put("goodsNet", money(o.getGoodsNet()));
        p.put("deliveryPriceNet", money(o.getDeliveryPriceNet()));
        p.put("commissionNet", money(o.getCommissionNet()));
        p.put("totalGross", money(o.getTotalGross()));
        p.put("deliveryWindow", window(o));
        p.put("deliveryLocationId", o.getDeliveryLocationId());
        p.put("riskTier", o.getRiskTier());
        p.put("rfqAwardId", o.getRfqAwardId());
        p.put("rfqId", o.getRfqId());
        event(o, "OrderSubmitted", p);
    }

    public void statusChanged(OrderEn o, OrderEn.StatusChange change) {
        Map<String, Object> p = base(o);
        p.put("from", change.from());
        p.put("to", change.to());
        p.put("reason", change.reason());
        p.put("changedBy", change.changedBy());
        p.put("at", clock.instant());
        event(o, "OrderStatusChanged", p);
    }

    public void orderCancelled(OrderEn o, String reason, boolean refundRequired) {
        Map<String, Object> p = base(o);
        p.put("reason", reason);
        p.put("refundRequired", refundRequired);
        p.put("rfqAwardId", o.getRfqAwardId());
        event(o, "OrderCancelled", p);
    }

    public void orderDisputed(OrderEn o, DisputeEn d) {
        Map<String, Object> p = base(o);
        p.put("disputeId", d.getId());
        p.put("disputeNumber", d.getNumber());
        p.put("reason", d.getReason());
        p.put("openedBy", d.getOpenedBy());
        p.put("claimedAmount", money(d.getClaimGross()));
        event(o, "OrderDisputed", p);
    }

    public void disputeResolved(OrderEn o, DisputeEn d) {
        Map<String, Object> p = base(o);
        p.put("disputeId", d.getId());
        p.put("decision", d.getDecision());
        p.put("amountGross", money(d.getDecidedAmountGross()));
        event(o, "OrderDisputeResolved", p);
    }

    public void orderCompleted(OrderEn o) {
        Map<String, Object> p = base(o);
        p.put("completedAt", o.getCompletedAt());
        p.put("onTime", o.getOnTime() == null || o.getOnTime());
        p.put("inFull", o.getInFull() == null || o.getInFull());
        double hours = java.time.Duration.between(o.getPlacedAt(),
                o.getDeliveredAt() != null ? o.getDeliveredAt() : o.getCompletedAt()).toMinutes() / 60.0;
        p.put("leadTimeHours", Math.round(hours * 10) / 10.0);
        p.put("goodsNet", money(o.getGoodsNet()));
        p.put("commissionNet", money(o.getCommissionNet()));
        event(o, "OrderCompleted", p);
    }

    public void riskReviewRequested(OrderEn o, UUID reviewId, Collection<String> rules) {
        Map<String, Object> p = base(o);
        p.put("reviewId", reviewId);
        p.put("tier", o.getRiskTier());
        p.put("rules", List.copyOf(rules));
        p.put("reasons", List.copyOf(rules));
        p.put("amountGross", money(o.getTotalGross()));
        event(o, "OrderRiskReviewRequested", p);
    }

    public void riskReviewDecided(OrderEn o, UUID reviewId, String decision, String decidedBy) {
        Map<String, Object> p = base(o);
        p.put("reviewId", reviewId);
        p.put("decision", decision);
        p.put("decidedBy", decidedBy);
        event(o, "OrderRiskReviewDecided", p);
    }

    // ------------------------------------------------------------------------------- inventory-commands

    public void reserveStock(OrderEn o) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", o.getId());
        p.put("orderNumber", o.getOrderNumber());
        p.put("sellerCompanyId", o.getSellerCompanyId());
        p.put("buyerCompanyId", o.getBuyerCompanyId());
        p.put("lines", o.getLines().stream().map(l -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("offerId", l.getOfferId());
            m.put("productId", blankToNull(l.getMasterProductId()));
            m.put("sku", blankToNull(l.getGtin()));
            m.put("qty", l.getQuantity());
            return m;
        }).toList());
        p.put("dropOff", o.getLocationLat() == null || o.getLocationLon() == null ? null
                : Map.of("lat", o.getLocationLat(), "lon", o.getLocationLon()));
        p.put("expiresAt", o.getPaymentDueAt());
        // BL-57: chosen sourcing option (vault 39 §2.1 step 4); empty = inventory applies ADR-012
        p.put("preferredAllocation", preferredAllocation(o));
        command(o, Topics.INVENTORY_COMMANDS, "ReserveStock", p);
    }

    private List<Map<String, Object>> preferredAllocation(OrderEn o) {
        String raw = o.getPreferredAllocation();
        if (raw == null || raw.isBlank()) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        for (JsonNode a : json.readTree(raw)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("warehouseId", a.path("warehouseId").asString());
            m.put("offerId", a.path("offerId").asString());
            m.put("qty", a.path("qty").asInt());
            out.add(m);
        }
        return out;
    }

    public void confirmReservation(OrderEn o) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", o.getId());
        p.put("reservationId", o.getReservationId());
        command(o, Topics.INVENTORY_COMMANDS, "ConfirmReservation", p);
    }

    public void consumeStock(OrderEn o, OrderShipmentEn s) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", o.getId());
        p.put("reservationId", o.getReservationId());
        p.put("shipmentId", s.getShipmentId());
        p.put("warehouseId", s.getWarehouseId());
        p.put("buyerCompanyId", o.getBuyerCompanyId());
        p.put("pickedQty", List.of());
        command(o, Topics.INVENTORY_COMMANDS, "ConsumeStock", p);
    }

    public void releaseReservation(OrderEn o, String reason) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", o.getId());
        p.put("reservationId", o.getReservationId());
        p.put("reason", reason);
        command(o, Topics.INVENTORY_COMMANDS, "ReleaseReservation", p);
    }

    // --------------------------------------------------------------------------------- billing-commands

    public void issueInvoices(OrderEn o, Collection<String> expectedKinds) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", o.getId());
        p.put("orderNumber", o.getOrderNumber());
        p.put("seller", Map.of("companyId", o.getSellerCompanyId()));
        p.put("buyer", Map.of("companyId", o.getBuyerCompanyId()));
        List<Map<String, Object>> lines = new ArrayList<>(o.getLines().stream().map(l -> {
            Map<String, Object> m = line(l);
            m.put("unit", l.getUnit());
            m.put("lineVat", money(l.getLineVat()));
            return m;
        }).toList());
        boolean sellerDelivery = DeliveryModes.isSeller(o.getDeliveryMode());
        if (sellerDelivery) {
            // WS-6 §5.13 / §19.1: the seller invoices its own delivery as a line of the goods invoice, no commission
            lines.add(sellerDeliveryLine(o));
        }
        p.put("lines", lines);
        p.put("delivery", Map.of("priceNet", money(sellerDelivery ? ZERO : o.getDeliveryPriceNet()), "vatRate", 23));
        p.put("goodsNet", money(o.getGoodsNet()));
        p.put("vat", money(o.getVatAmount()));
        p.put("totalGross", money(o.getTotalGross()));
        p.put("commission", Map.of("ratePct", averageCommissionRate(o), "net", money(o.getCommissionNet())));
        p.put("saleDate", LocalDate.ofInstant(clock.instant(), NexlifyTime.ZONE));
        p.put("paymentDueAt", o.getPaymentDueAt());
        p.put("expectedInvoiceKinds", List.copyOf(expectedKinds));
        command(o, Topics.BILLING_COMMANDS, "IssueInvoices", p);
    }

    public void cancelInvoices(OrderEn o, String reason) {
        command(o, Topics.BILLING_COMMANDS, "CancelInvoices", orderReason(o, reason));
    }

    public void issueCreditNote(OrderEn o, BigDecimal amountGross, String reason, DisputeEn dispute) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", o.getId());
        p.put("invoiceKind", "GOODS");
        p.put("amountGross", money(amountGross));
        p.put("reason", reason);
        p.put("disputeId", dispute == null ? null : dispute.getId());
        p.put("disputeNumber", dispute == null ? null : dispute.getNumber());
        command(o, Topics.BILLING_COMMANDS, "IssueCreditNote", p);
    }

    public void refundPayment(OrderEn o, BigDecimal amount, String reason) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", o.getId());
        p.put("amount", money(amount));
        p.put("reason", reason);
        command(o, Topics.BILLING_COMMANDS, "RefundPayment", p);
    }

    // ------------------------------------------------------------------------------- logistics-commands

    public void createShipments(OrderEn o) {
        Map<String, List<OrderAllocationEn>> byWarehouse = o.getAllocations().stream()
                .collect(Collectors.groupingBy(OrderAllocationEn::getWarehouseId, LinkedHashMap::new, Collectors.toList()));
        Map<String, OrderLineEn> lineByOffer = o.getLines().stream()
                .collect(Collectors.toMap(OrderLineEn::getOfferId, l -> l, (a, b) -> a));
        List<Map<String, Object>> pickups = new ArrayList<>();
        byWarehouse.forEach((warehouseId, allocations) -> {
            Map<String, BigDecimal> qtyByOffer = allocations.stream().collect(Collectors.groupingBy(
                    OrderAllocationEn::getOfferId, LinkedHashMap::new,
                    Collectors.reducing(BigDecimal.ZERO, OrderAllocationEn::getQuantity, BigDecimal::add)));
            List<Map<String, Object>> lines = new ArrayList<>();
            qtyByOffer.forEach((offerId, qty) -> {
                OrderLineEn l = lineByOffer.get(offerId);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("offerId", offerId);
                m.put("productId", l == null ? null : blankToNull(l.getMasterProductId()));
                m.put("sku", l == null ? null : blankToNull(l.getGtin()));
                m.put("name", l == null ? null : l.getProductName());
                m.put("qty", qty.stripTrailingZeros().toPlainString());
                lines.add(m);
            });
            pickups.add(Map.of("warehouseId", warehouseId, "lines", lines));
        });
        Map<String, Object> dropOff = new LinkedHashMap<>();
        dropOff.put("locationId", o.getDeliveryLocationId());
        dropOff.put("lat", o.getLocationLat());
        dropOff.put("lon", o.getLocationLon());
        dropOff.put("address", java.util.stream.Stream.of(o.getLocationAddress(), o.getLocationCity())
                .filter(x -> x != null && !x.isBlank()).collect(Collectors.joining(", ")));
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", o.getId());
        p.put("orderNumber", o.getOrderNumber());
        p.put("sellerCompanyId", o.getSellerCompanyId());
        p.put("buyerCompanyId", o.getBuyerCompanyId());
        p.put("buyerName", o.getBuyerName());
        p.put("sellerName", o.getSellerName());
        p.put("pickups", pickups);
        p.put("dropOff", dropOff);
        p.put("window", window(o));
        p.put("quoteId", o.getDeliveryQuoteId());
        p.put("deliveryMode", deliveryMode(o));
        p.put("deliveryPriceNet", money(o.getDeliveryPriceNet()));
        command(o, Topics.LOGISTICS_COMMANDS, "CreateShipments", p);
    }

    public void cancelShipments(OrderEn o, String reason) {
        command(o, Topics.LOGISTICS_COMMANDS, "CancelShipments", orderReason(o, reason));
    }

    // ---------------------------------------------------------------------------------------- helpers

    private void event(OrderEn o, String type, Map<String, Object> payload) {
        outbox.write(AGGREGATE, o.getId(), Topics.ORDER_EVENTS, type, 1, o.getBuyerCompanyId(), payload);
    }

    private void command(OrderEn o, String topic, String type, Map<String, Object> payload) {
        outbox.write(AGGREGATE, o.getId(), topic, type, 1, o.getBuyerCompanyId(), payload);
    }

    private static Map<String, Object> base(OrderEn o) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", o.getId());
        p.put("orderNumber", o.getOrderNumber());
        p.put("buyerCompanyId", o.getBuyerCompanyId());
        p.put("sellerCompanyId", o.getSellerCompanyId());
        // WS-6 §5.13, additive: who carries the order (PLATFORM | SELLER)
        p.put("deliveryMode", deliveryMode(o));
        return p;
    }

    static final String SELLER_DELIVERY_OFFER = "DELIVERY";
    private static final BigDecimal ZERO = new BigDecimal("0.00");

    private static String deliveryMode(OrderEn o) {
        return DeliveryModes.isSeller(o.getDeliveryMode()) ? DeliveryModes.SELLER : DeliveryModes.PLATFORM;
    }

    /** The seller's delivery as a goods-invoice line: 1 usł. at the quoted price, VAT 23 %, commission 0 %. */
    private static Map<String, Object> sellerDeliveryLine(OrderEn o) {
        BigDecimal net = o.getDeliveryPriceNet().setScale(2, java.math.RoundingMode.HALF_UP);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("offerId", SELLER_DELIVERY_OFFER);
        m.put("productId", null);
        m.put("sku", null);
        m.put("name", "Dostawa transportem sprzedawcy — zamówienie " + o.getOrderNumber());
        m.put("qty", 1);
        m.put("unitPriceNet", money(net));
        m.put("vatRate", PricingService.VAT_23);
        m.put("lineNet", money(net));
        m.put("priceSource", null);
        m.put("unit", "usł.");
        m.put("commissionRatePct", BigDecimal.ZERO);
        m.put("commissionNet", money(ZERO));
        m.put("lineVat", money(PricingService.vat(net, PricingService.VAT_23)));
        return m;
    }

    private static Map<String, Object> orderReason(OrderEn o, String reason) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", o.getId());
        p.put("reason", reason);
        return p;
    }

    private static Map<String, Object> line(OrderLineEn l) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("offerId", l.getOfferId());
        m.put("productId", blankToNull(l.getMasterProductId()));
        m.put("sku", blankToNull(l.getGtin()));
        m.put("name", l.getProductName());
        m.put("qty", l.getQuantity());
        m.put("unitPriceNet", money(l.getUnitPriceNet()));
        m.put("vatRate", l.getVatRate());
        m.put("lineNet", money(l.getLineNet()));
        m.put("priceSource", l.getPriceSource());
        // additive (vault 35 §10, BL-52): snapshots the profit marts use instead of deriving them
        m.put("masterProductId", blankToNull(l.getMasterProductId()));
        m.put("categoryId", blankToNull(l.getCategoryId()));
        m.put("unit", l.getUnit());
        m.put("commissionRatePct", l.getCommissionRatePct());
        m.put("commissionNet", money(l.getCommissionNet()));
        m.put("unitCostEstimateNet", l.getUnitCostEstimate() == null ? null : money(l.getUnitCostEstimate()));
        return m;
    }

    private static Map<String, Object> window(OrderEn o) {
        Map<String, Object> w = new LinkedHashMap<>();
        w.put("from", o.getDeliveryWindowFrom());
        w.put("to", o.getDeliveryWindowTo());
        return w;
    }

    private static BigDecimal averageCommissionRate(OrderEn o) {
        return o.getLines().stream().map(OrderLineEn::getCommissionRatePct).findFirst().orElse(new BigDecimal("3"));
    }

    static Money money(BigDecimal amount) {
        return amount == null ? null : Money.of(amount.toPlainString(), Money.PLN);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
