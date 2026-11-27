package com.marianciuc.nexifly.orders.sourcing;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.orders.delivery.DeliveryQuoteService;
import com.marianciuc.nexifly.orders.directory.CompanyDirectory;
import com.marianciuc.nexifly.orders.pricing.PricedLine;
import com.marianciuc.nexifly.orders.pricing.PricingService;
import com.marianciuc.nexifly.orders.web.Views;

/**
 * orders facade {@code POST /api/v1/orders/cart/offer-comparison} (vault 39 §2.2 / §5): for offers of different
 * sellers of one master product, the buyer's server price (agreements, tiers) and the delivery quote of each seller
 * as if the offer alone were ordered — inventory ranks them by landed cost ({@code best-offers}). Read-only: nothing
 * is stored, no quote id is issued (checkout quotes again). Pickup = the seller's first sourcing option, else the
 * offer's suggested warehouse; logistic down → fallback tariff ({@code fallback = true}).
 */
@Service
public class OfferComparisonService {

    public record Line(String offerId, Integer qty) {
    }

    public record Request(String locationId, List<Line> lines) {
    }

    /**
     * Money fields are decimal strings (net). {@code error} = domain code when the offer cannot be ordered in this
     * quantity (e.g. {@code OFFER_QTY_RULE}, {@code CATALOG_SKU_INACTIVE}); then the prices are null.
     */
    public record OfferQuote(String offerId, String sellerCompanyId, int qty, String unitPriceNet, String priceSource,
                             String goodsNet, String deliveryPriceNet, String soloCostNet, String earliestDeliveryDate,
                             boolean fallback, String warehouseId, String error) {
    }

    public record Response(List<OfferQuote> quotes) {
    }

    private final PricingService pricing;
    private final CheckoutSourcing sourcing;
    private final DeliveryQuoteService delivery;
    private final CompanyDirectory directory;

    public OfferComparisonService(PricingService pricing, CheckoutSourcing sourcing, DeliveryQuoteService delivery,
                                  CompanyDirectory directory) {
        this.pricing = pricing;
        this.sourcing = sourcing;
        this.delivery = delivery;
        this.directory = directory;
    }

    public Response compare(UUID buyer, Request req) {
        List<OfferQuote> out = new ArrayList<>();
        List<Line> lines = req == null || req.lines() == null ? List.of() : req.lines();
        String locationId = req == null || req.locationId() == null ? "" : req.locationId();
        Views.DeliveryLocation location = locationId.isBlank() ? null : directory.location(buyer, locationId);
        for (Line l : lines) {
            int qty = l.qty() == null ? 0 : l.qty();
            if (l.offerId() == null || qty <= 0) continue;
            PricedLine priced;
            try {
                priced = pricing.price(buyer, List.of(new PricingService.LineInput(l.offerId(), qty))).getFirst();
            } catch (DomainException e) {
                out.add(new OfferQuote(l.offerId(), null, qty, null, null, null, null, null, null, false, null,
                        e.getCode()));
                continue;
            }
            UUID seller = priced.offer().sellerId();
            Map<UUID, List<SourcingCatalog.Candidate>> options = sourcing.options(List.of(priced), location);
            List<SourcingCatalog.Candidate> candidates = options.getOrDefault(seller, List.of());
            String warehouseId = priced.offer().warehouseId();
            String code = "";
            Double distance = null;
            if (!candidates.isEmpty() && candidates.getFirst().warehouses().size() == 1) {
                SourcingCatalog.Warehouse w = candidates.getFirst().warehouses().getFirst();
                warehouseId = w.warehouseId();
                code = w.code();
                distance = w.distanceKm();
            } else {
                distance = CheckoutSourcing.pickupDistance(List.of(priced), candidates);
            }
            SourcingRanker.Leg leg = delivery.leg(buyer, seller, locationId, location == null ? null : location.lat(),
                    location == null ? null : location.lon(), warehouseId == null ? "" : warehouseId, code,
                    List.of(priced), Map.of(priced.offer().id(), qty), distance);
            out.add(new OfferQuote(priced.offer().id(), seller.toString(), qty, Views.money(priced.unitPriceNet()),
                    priced.priceSource(), Views.money(priced.lineNet()), Views.money(leg.priceNet()),
                    Views.money(leg.soloCostNet()), leg.eta().toString(), leg.fallback(), warehouseId, null));
        }
        return new Response(out);
    }
}
