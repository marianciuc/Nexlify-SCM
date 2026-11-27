package com.marianciuc.nexifly.orders.pricing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.orders.config.OrdersProperties;
import com.marianciuc.nexifly.orders.domain.OrderErrors;
import com.marianciuc.nexifly.orders.domain.entity.PriceAgreementEn;
import com.marianciuc.nexifly.orders.repository.PriceAgreementRepository;

/**
 * Server-side pricing (I2, I3): contract price when active and qty ≥ minQty, else the offer tier for the qty;
 * VAT and commission rounded per line HALF_UP; commission min 1.00 PLN per order (note 35 §4).
 */
@Service
public class PricingService {

    public static final BigDecimal VAT_23 = new BigDecimal("23");
    private static final Set<String> SOURCES = Set.of("umowa", "cennik", "prog", "bazowa", "przetarg");
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final OfferCatalog catalog;
    private final PriceAgreementRepository agreements;
    private final OrdersProperties props;
    private final Clock clock;

    public PricingService(OfferCatalog catalog, PriceAgreementRepository agreements, OrdersProperties props, Clock clock) {
        this.catalog = catalog;
        this.agreements = agreements;
        this.props = props;
        this.clock = clock;
    }

    public record LineInput(String offerId, int quantity) {
    }

    /** Prices the cart. Duplicate offer lines are merged. */
    public List<PricedLine> price(UUID buyerCompanyId, List<LineInput> input) {
        if (input == null || input.isEmpty()) {
            throw OrderErrors.unprocessable(OrderErrors.CHECKOUT_EMPTY, "Cart is empty");
        }
        Map<String, Integer> qty = new LinkedHashMap<>();
        for (LineInput l : input) {
            if (l.offerId() == null || l.quantity() <= 0) {
                throw OrderErrors.unprocessable(OrderErrors.OFFER_QTY_RULE, "Quantity must be positive");
            }
            qty.merge(l.offerId(), l.quantity(), Integer::sum);
        }
        Map<String, OfferInfo> offers = catalog.findOffers(qty.keySet(), buyerCompanyId);
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        Map<String, List<PriceAgreementEn>> contract = new LinkedHashMap<>();
        for (PriceAgreementEn a : agreements.findByBuyerCompanyIdAndOfferIdIn(buyerCompanyId, qty.keySet())) {
            if (a.activeOn(today)) {
                contract.computeIfAbsent(a.getOfferId(), k -> new ArrayList<>()).add(a);
            }
        }
        List<PricedLine> lines = new ArrayList<>();
        qty.forEach((offerId, q) -> {
            OfferInfo offer = offers.get(offerId);
            if (offer == null) {
                throw OrderErrors.unprocessable(OrderErrors.CATALOG_OFFER_UNKNOWN, "Unknown offer " + offerId);
            }
            if (!"ACTIVE".equals(offer.status())) {
                throw OrderErrors.unprocessable(OrderErrors.CATALOG_SKU_INACTIVE, "Offer " + offerId + " is not active");
            }
            if (offer.sellerId().equals(buyerCompanyId)) {
                throw OrderErrors.unprocessable(OrderErrors.ORDER_SELF_PURCHASE, "Cannot buy own offer " + offerId);
            }
            if (!quantityAllowed(offer, q)) {
                throw OrderErrors.unprocessable(OrderErrors.OFFER_QTY_RULE,
                        "Quantity " + q + " violates MOQ " + offer.moq() + " / step " + offer.step() + " of " + offerId);
            }
            lines.add(priceLine(offer, q, agreementFor(offer, contract.getOrDefault(offerId, List.of()))));
        });
        return lines;
    }

    /**
     * The agreement of the offer's own seller (an agreement row of another seller for the same offer id is never a
     * contract for this offer); with several active periods the latest {@code validFrom} wins.
     */
    static PriceAgreementEn agreementFor(OfferInfo offer, List<PriceAgreementEn> active) {
        PriceAgreementEn best = null;
        for (PriceAgreementEn a : active) {
            if (offer.sellerId().equals(a.getSellerCompanyId())
                    && (best == null || a.getValidFrom().isAfter(best.getValidFrom()))) {
                best = a;
            }
        }
        return best;
    }

    PricedLine priceLine(OfferInfo offer, int q, PriceAgreementEn agreement) {
        BigDecimal unit;
        String source;
        if (agreement != null && q >= agreement.getMinQty()) {
            unit = agreement.getAgreedPriceNet();
            source = "umowa";
        } else {
            int idx = tierIndex(offer.tiers(), q);
            if (idx < 0) {
                throw OrderErrors.unprocessable(OrderErrors.CATALOG_SKU_INACTIVE, "Offer " + offer.id() + " has no price");
            }
            unit = offer.tiers().get(idx).unitPrice();
            String declared = offer.priceSource() == null ? "" : offer.priceSource().toLowerCase();
            source = idx > 0 ? "prog" : "cennik".equals(declared) || "przetarg".equals(declared) ? declared : "bazowa";
        }
        unit = unit.setScale(2, RoundingMode.HALF_UP);
        BigDecimal vatRate = offer.vatRate() == null ? VAT_23 : offer.vatRate();
        BigDecimal lineNet = unit.multiply(BigDecimal.valueOf(q)).setScale(2, RoundingMode.HALF_UP);
        BigDecimal lineVat = vat(lineNet, vatRate);
        BigDecimal rate = offer.commissionRatePct() == null ? props.commissionRatePct() : offer.commissionRatePct();
        BigDecimal commission = lineNet.multiply(rate).divide(HUNDRED, 2, RoundingMode.HALF_UP);
        if (!SOURCES.contains(source)) source = "bazowa";
        return new PricedLine(offer, q, unit, source, vatRate, lineNet, lineVat, rate, commission);
    }

    /** Order-level commission: Σ line commission, at least {@code commission-min-per-order}. */
    public BigDecimal orderCommission(List<PricedLine> lines) {
        BigDecimal sum = lines.stream().map(PricedLine::commissionNet).reduce(BigDecimal.ZERO, BigDecimal::add);
        return sum.max(props.commissionMinPerOrder()).setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal vat(BigDecimal net, BigDecimal ratePct) {
        return net.multiply(ratePct).divide(HUNDRED, 2, RoundingMode.HALF_UP);
    }

    static int tierIndex(List<OfferInfo.Tier> tiers, int q) {
        int match = tiers.isEmpty() ? -1 : 0;
        for (int i = 0; i < tiers.size(); i++) {
            if (q >= tiers.get(i).minQty()) match = i;
        }
        return match;
    }

    static boolean quantityAllowed(OfferInfo offer, int q) {
        int moq = Math.max(1, offer.moq());
        int step = Math.max(1, offer.step());
        return q >= moq && (q - moq) % step == 0;
    }
}
