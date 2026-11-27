package com.marianciuc.nexifly.orders.sourcing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.marianciuc.nexifly.orders.delivery.DeliveryQuoteService;
import com.marianciuc.nexifly.orders.domain.entity.DeliveryQuoteEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderAllocationEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderLineEn;
import com.marianciuc.nexifly.orders.pricing.OfferCatalog;
import com.marianciuc.nexifly.orders.pricing.OfferInfo;
import com.marianciuc.nexifly.orders.pricing.PricedLine;
import com.marianciuc.nexifly.orders.pricing.PricingService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Vault 39 §2.1 step 4: "Если остаток изменился — откат к стандартному правилу ADR-012 с повторной квотой". When
 * inventory could not honour {@code ReserveStock.preferredAllocation} and reserved by ADR-012 instead, the shipments
 * leave from other warehouses than quoted: orders re-quotes delivery for the actual allocation (one logistic quote per
 * warehouse, fallback tariff when logistic is down) before {@code IssueInvoices}, so the TRANSPORT invoice matches
 * the shipments. Orders without a preference (plain ADR-012 quote) are never re-quoted. Runs in the saga transaction.
 */
@Component
public class SourcingRequote {

    private static final Logger log = LoggerFactory.getLogger(SourcingRequote.class);

    private final DeliveryQuoteService delivery;
    private final OfferCatalog catalog;
    private final JsonMapper json;

    public SourcingRequote(DeliveryQuoteService delivery, OfferCatalog catalog, JsonMapper json) {
        this.delivery = delivery;
        this.catalog = catalog;
        this.json = json;
    }

    /** @return true when the order's delivery was re-quoted (price, VAT, total and quote id updated) */
    public boolean afterReservation(OrderEn order) {
        Map<String, Integer> preferred = preferred(order.getPreferredAllocation());
        if (preferred.isEmpty() || order.getAllocations().isEmpty()) return false;
        Map<String, Map<String, Integer>> actualByWarehouse = new LinkedHashMap<>();
        Map<String, Integer> actual = new TreeMap<>();
        for (OrderAllocationEn a : order.getAllocations()) {
            int qty = a.getQuantity() == null ? 0 : a.getQuantity().intValue();
            actual.merge(a.getWarehouseId() + "|" + a.getOfferId(), qty, Integer::sum);
            actualByWarehouse.computeIfAbsent(a.getWarehouseId(), k -> new LinkedHashMap<>())
                    .merge(a.getOfferId(), qty, Integer::sum);
        }
        if (actual.equals(preferred)) return false;

        List<PricedLine> lines = lines(order);
        List<SourcingRanker.Leg> legs = new ArrayList<>();
        for (Map.Entry<String, Map<String, Integer>> w : actualByWarehouse.entrySet()) {
            legs.add(delivery.leg(order.getBuyerCompanyId(), order.getSellerCompanyId(),
                    order.getDeliveryLocationId() == null ? "" : order.getDeliveryLocationId(), order.getLocationLat(),
                    order.getLocationLon(), w.getKey(), "", lines, w.getValue(), null));
        }
        List<Map<String, Object>> allocation = new ArrayList<>();
        actualByWarehouse.forEach((wh, byOffer) -> byOffer.forEach((offer, qty) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("warehouseId", wh);
            m.put("offerId", offer);
            m.put("qty", qty);
            allocation.add(m);
        }));
        DeliveryQuoteEn q = delivery.saveRequote(order.getBuyerCompanyId(), order.getSellerCompanyId(),
                order.getDeliveryLocationId() == null ? "" : order.getDeliveryLocationId(), legs,
                json.writeValueAsString(allocation));

        BigDecimal oldDelivery = order.getDeliveryPriceNet();
        BigDecimal newDelivery = q.getPriceNet();
        BigDecimal vat = order.getVatAmount().subtract(PricingService.vat(oldDelivery, PricingService.VAT_23))
                .add(PricingService.vat(newDelivery, PricingService.VAT_23));
        order.setDeliveryPriceNet(newDelivery);
        order.setVatAmount(vat.setScale(2, RoundingMode.HALF_UP));
        order.setTotalGross(order.getGoodsNet().add(newDelivery).add(vat).setScale(2, RoundingMode.HALF_UP));
        order.setDeliveryQuoteId(q.getId().toString());
        order.setQuoteSource(q.isFallback() ? "FALLBACK" : "GRAPHHOPPER");
        order.setPreferredAllocation(q.getPreferredAllocation());
        log.info("order {}: reservation fell back to ADR-012 ({} → {}), delivery re-quoted {} → {}",
                order.getOrderNumber(), preferred.keySet(), actual.keySet(), oldDelivery, newDelivery);
        return true;
    }

    /** warehouseId|offerId → qty of the stored preference; empty without one. */
    Map<String, Integer> preferred(String raw) {
        Map<String, Integer> out = new TreeMap<>();
        if (raw == null || raw.isBlank()) return out;
        for (JsonNode a : json.readTree(raw)) {
            int qty = a.path("qty").asInt();
            if (qty > 0) out.merge(a.path("warehouseId").asString() + "|" + a.path("offerId").asString(), qty,
                    Integer::sum);
        }
        return out;
    }

    /** Order lines with the catalog's logistic profile (weight); a catalog outage only loses the weight. */
    private List<PricedLine> lines(OrderEn order) {
        Map<String, OfferInfo> offers;
        try {
            offers = catalog.findOffers(order.getLines().stream().map(OrderLineEn::getOfferId).distinct().toList(),
                    order.getBuyerCompanyId());
        } catch (RuntimeException e) {
            log.info("catalog unavailable for the re-quote of {} ({})", order.getOrderNumber(), e.getMessage());
            offers = Map.of();
        }
        List<PricedLine> out = new ArrayList<>();
        for (OrderLineEn l : order.getLines()) {
            OfferInfo o = offers.get(l.getOfferId());
            if (o == null) {
                o = new OfferInfo(l.getOfferId(), l.getMasterProductId(), order.getSellerCompanyId(),
                        order.getSellerName(), order.getSellerCity(), order.getSellerNip(), 0, "ACTIVE", List.of(),
                        l.getPriceSource(), 1, 1, l.getUnit(), null, 0, l.getProductName(), l.getGtin(),
                        l.getVatRate(), l.getCommissionRatePct(), l.getUnitCostEstimate(), null, l.getCategoryId());
            }
            out.add(new PricedLine(o, l.getQuantity(), l.getUnitPriceNet(), l.getPriceSource(), l.getVatRate(),
                    l.getLineNet(), l.getLineVat(), l.getCommissionRatePct(), l.getCommissionNet()));
        }
        return out;
    }
}
