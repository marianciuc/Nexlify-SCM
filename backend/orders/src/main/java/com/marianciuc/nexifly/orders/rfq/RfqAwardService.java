package com.marianciuc.nexifly.orders.rfq;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.orders.config.OrdersProperties;
import com.marianciuc.nexifly.orders.directory.CompanyDirectory;
import com.marianciuc.nexifly.orders.sourcing.CheckoutSourcing;
import com.marianciuc.nexifly.orders.web.Views;
import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.SagaStep;
import com.marianciuc.nexifly.orders.domain.entity.CheckoutGroupEn;
import com.marianciuc.nexifly.orders.domain.entity.CompanyDirectoryEn;
import com.marianciuc.nexifly.orders.domain.entity.DeliveryQuoteEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderLineEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderSagaEn;
import com.marianciuc.nexifly.orders.support.Json;
import com.marianciuc.nexifly.orders.pricing.OfferCatalog;
import com.marianciuc.nexifly.orders.pricing.OfferInfo;
import com.marianciuc.nexifly.orders.pricing.PricedLine;
import com.marianciuc.nexifly.orders.pricing.PricingService;
import com.marianciuc.nexifly.orders.repository.CheckoutGroupRepository;
import com.marianciuc.nexifly.orders.repository.CompanyDirectoryRepository;
import com.marianciuc.nexifly.orders.repository.CompanyRiskRepository;
import com.marianciuc.nexifly.orders.repository.OrderRepository;
import com.marianciuc.nexifly.orders.repository.OrderSagaRepository;
import com.marianciuc.nexifly.orders.risk.RiskPolicy;
import com.marianciuc.nexifly.orders.risk.RiskReviewService;
import com.marianciuc.nexifly.orders.saga.OrderSagaOrchestrator;

import tools.jackson.databind.JsonNode;

/**
 * {@code rfq-events/RfqAwarded} → orders (flow 43, F-02; contract {@code docs/contracts/events/rfq-events.md}).
 * One order per award (seller × address), prices taken from the awarded bid ({@code priceSource = przetarg}),
 * {@code source = RFQ}, quote id nullable; RiskPolicy applies (review/reject → DRAFT held for finance), then the
 * normal saga starts. Accepts v2 (one award per event, fields at the root) and the {@code awards[]} form.
 * Idempotent by award: {@code awardId}, or {@code rfqId + sellerCompanyId} when the event has no awardId
 * (unique index on {@code rfq_award_id}).
 */
@Service
public class RfqAwardService {

    private static final Logger log = LoggerFactory.getLogger(RfqAwardService.class);

    private final OrderRepository orders;
    private final OrderSagaRepository sagas;
    private final CheckoutGroupRepository groups;
    private final CompanyDirectoryRepository directory;
    private final CompanyRiskRepository risks;
    private final CheckoutSourcing sourcing;
    private final CompanyDirectory companies;
    private final PricingService pricing;
    private final OrderSagaOrchestrator saga;
    private final RiskReviewService riskReviews;
    private final OfferCatalog catalog;
    private final OrdersProperties props;
    private final Clock clock;

    public RfqAwardService(OrderRepository orders, OrderSagaRepository sagas, CheckoutGroupRepository groups,
                           CompanyDirectoryRepository directory, CompanyRiskRepository risks,
                           CheckoutSourcing sourcing, CompanyDirectory companies, PricingService pricing,
                           OrderSagaOrchestrator saga, RiskReviewService riskReviews, OfferCatalog catalog,
                           OrdersProperties props, Clock clock) {
        this.orders = orders;
        this.sagas = sagas;
        this.groups = groups;
        this.directory = directory;
        this.risks = risks;
        this.sourcing = sourcing;
        this.companies = companies;
        this.pricing = pricing;
        this.saga = saga;
        this.riskReviews = riskReviews;
        this.catalog = catalog;
        this.props = props;
        this.clock = clock;
    }

    /** Runs inside the IdempotentConsumer transaction. */
    public void onRfqAwarded(JsonNode p) {
        UUID rfqId = Json.uuid(p, "rfqId");
        UUID buyer = Json.uuid(p, "buyerCompanyId");
        if (rfqId == null || buyer == null) throw new IllegalArgumentException("RfqAwarded without rfqId/buyerCompanyId");
        if (p.path("awards").isArray()) {
            for (JsonNode award : p.path("awards")) createOrder(p, award, rfqId, buyer);
        } else {
            createOrder(p, p, rfqId, buyer);
        }
    }

    private void createOrder(JsonNode root, JsonNode award, UUID rfqId, UUID buyer) {
        UUID seller = Json.uuid(award, "sellerCompanyId");
        if (seller == null) throw new IllegalArgumentException("award without sellerCompanyId");
        if (seller.equals(buyer)) throw new IllegalArgumentException("award to the buyer itself");
        UUID awardId = Json.uuid(award, "awardId") != null ? Json.uuid(award, "awardId")
                : UUID.nameUUIDFromBytes((rfqId + ":" + seller).getBytes(StandardCharsets.UTF_8));
        if (orders.findByRfqAwardId(awardId).isPresent()) {
            log.info("RfqAwarded {} for seller {} already has an order", rfqId, seller);
            return;
        }
        Instant now = clock.instant();
        String rfqNumber = Json.str(root, "rfqNumber");
        String locationId = Json.str(award, "deliveryLocationId") != null ? Json.str(award, "deliveryLocationId")
                : Json.str(root, "deliveryLocationId");
        CompanyDirectoryEn sellerInfo = directory.findById(seller).orElse(null);
        CompanyDirectoryEn buyerInfo = directory.findById(buyer).orElse(null);

        Map<String, OfferInfo> catalogOffers = catalogOffers(award.path("lines"), buyer);
        List<OrderLineEn> lines = new ArrayList<>();
        List<PricedLine> priced = new ArrayList<>();
        int no = 1;
        for (JsonNode l : award.path("lines")) {
            String offerId = Json.str(l, "offerId");
            int qty = Json.integer(l, "qty", 0);
            BigDecimal unit = Json.money(l, "unitPriceNet");
            if (offerId == null || qty <= 0 || unit == null) throw new IllegalArgumentException("invalid award line");
            unit = unit.setScale(2, RoundingMode.HALF_UP);
            BigDecimal vatRate = Json.has(l, "vatRate") ? new BigDecimal(l.path("vatRate").asString()) : PricingService.VAT_23;
            BigDecimal lineNet = unit.multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP);
            BigDecimal rate = props.commissionRatePct();
            OrderLineEn line = new OrderLineEn();
            line.setId(UUID.randomUUID());
            line.setLineNo(no++);
            line.setOfferId(offerId);
            String mp = Json.str(l, "masterProductId") != null ? Json.str(l, "masterProductId") : Json.str(l, "productId");
            line.setMasterProductId(mp == null ? "" : mp);
            line.setProductName(Json.str(l, "name") == null ? offerId : Json.str(l, "name"));
            line.setGtin(gtin(l, catalogOffers.get(offerId)));
            line.setQuantity(qty);
            line.setUnit(Json.str(l, "unit") == null ? "szt." : Json.str(l, "unit"));
            line.setUnitPriceNet(unit);
            line.setPriceSource("przetarg");
            line.setVatRate(vatRate);
            line.setLineNet(lineNet);
            line.setLineVat(PricingService.vat(lineNet, vatRate));
            line.setCommissionRatePct(rate);
            line.setCommissionNet(lineNet.multiply(rate).divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP));
            OfferInfo known = catalogOffers.get(offerId);
            if (known != null) {
                line.setCategoryId(known.categoryId());
                line.setUnitCostEstimate(known.unitCostEstimate());
            }
            lines.add(line);
            OfferInfo info = new OfferInfo(offerId, line.getMasterProductId(), seller,
                    sellerInfo == null ? "" : sellerInfo.getName(), sellerInfo == null ? "" : sellerInfo.getCity(),
                    sellerInfo == null ? "" : sellerInfo.getNip(), 0, "ACTIVE", List.of(), "przetarg", 1, 1,
                    line.getUnit(), known == null ? null : known.deliveryFrom(), known == null ? 0 : known.weightKg(),
                    line.getProductName(), line.getGtin(), vatRate, rate, line.getUnitCostEstimate(),
                    known == null ? null : known.warehouseId(), line.getCategoryId());
            priced.add(new PricedLine(info, qty, unit, "przetarg", vatRate, lineNet, line.getLineVat(), rate,
                    line.getCommissionNet()));
        }
        if (lines.isEmpty()) throw new IllegalArgumentException("award without lines");

        // delivery: price agreed at the award, else a fresh quote (logistic or fallback tariff)
        BigDecimal deliveryNet = Json.money(award, "deliveryPriceNet");
        String quoteId = Json.str(award, "deliveryQuoteId");
        String quoteSource = "RFQ";
        String preferredAllocation = null;
        Views.DeliveryLocation location = locationId == null || locationId.isBlank() ? null
                : companies.location(buyer, locationId);
        if (deliveryNet == null) {
            // same sourcing as checkout (BL-57, vault 39 §2.1): ranked option → ReserveStock.preferredAllocation
            DeliveryQuoteEn q = sourcing.quoteSeller(buyer, seller, locationId == null ? "" : locationId, location,
                    priced, null);
            deliveryNet = q.getPriceNet();
            quoteId = q.getId().toString();
            quoteSource = q.isFallback() ? "FALLBACK" : "GRAPHHOPPER";
            preferredAllocation = q.getPreferredAllocation();
        }
        deliveryNet = deliveryNet.setScale(2, RoundingMode.HALF_UP);
        BigDecimal goodsNet = lines.stream().map(OrderLineEn::getLineNet).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal vat = lines.stream().map(OrderLineEn::getLineVat).reduce(BigDecimal.ZERO, BigDecimal::add)
                .add(PricingService.vat(deliveryNet, PricingService.VAT_23));
        BigDecimal totalGross = goodsNet.add(deliveryNet).add(vat);

        RiskPolicy.BuyerRisk buyerRisk = risks.findById(buyer)
                .map(r -> new RiskPolicy.BuyerRisk(r.getTier(), r.getScore() == null ? null : r.getScore().intValue(),
                        r.getAgeDays(), r.getComputedAt()))
                .orElse(null);
        long unpaid = orders.countByBuyerCompanyIdAndStatusIn(buyer,
                EnumSet.of(OrderStatus.AWAITING_PAYMENT, OrderStatus.PAYMENT_FAILED));
        RiskPolicy.Result risk = RiskPolicy.evaluate(buyerRisk, unpaid, totalGross, null, now);
        boolean review = risk.decision() != RiskPolicy.Decision.ALLOW;

        CheckoutGroupEn group = groups.findByBuyerCompanyIdAndIdempotencyKey(buyer, "rfq:" + rfqId).orElseGet(() -> {
            CheckoutGroupEn g = new CheckoutGroupEn();
            g.setId(UUID.randomUUID());
            g.setBuyerCompanyId(buyer);
            g.setIdempotencyKey("rfq:" + rfqId);
            g.setRequestHash("rfq");
            g.setCreatedAt(now);
            return groups.save(g);
        });

        OrderEn order = OrderEn.create(UUID.randomUUID(), saga.nextOrderNumber(now),
                review ? OrderStatus.DRAFT : OrderStatus.SUBMITTED, now, "SYSTEM",
                rfqNumber == null ? "Przetarg" : "Przetarg " + rfqNumber);
        order.setSource("RFQ");
        order.setCheckoutGroupId(group.getId());
        order.setBuyerCompanyId(buyer);
        order.setSellerCompanyId(seller);
        order.setPlacedBy(rfqNumber == null ? "Przetarg" : "Przetarg " + rfqNumber);
        order.setGoodsNet(goodsNet.setScale(2, RoundingMode.HALF_UP));
        order.setVatAmount(vat.setScale(2, RoundingMode.HALF_UP));
        order.setDeliveryPriceNet(deliveryNet);
        order.setTotalGross(totalGross.setScale(2, RoundingMode.HALF_UP));
        order.setCommissionNet(pricing.orderCommission(priced));
        order.setDeliveryLocationId(locationId == null ? "" : locationId);
        order.setLocationName("Adres dostawy");
        order.setLocationAddress(buyerInfo == null ? "" : buyerInfo.getAddress());
        order.setLocationCity(buyerInfo == null ? "" : buyerInfo.getCity());
        order.setLocationHasGeo(true);
        if (location != null && location.lat() != null && location.lon() != null) {
            order.setLocationLat(location.lat());
            order.setLocationLon(location.lon());
        }
        order.setPreferredAllocation(preferredAllocation);
        Instant[] window = window(root, award);
        order.setDeliveryWindowFrom(window[0]);
        order.setDeliveryWindowTo(window[1]);
        order.setDeliveryQuoteId(quoteId);
        order.setQuoteSource(quoteSource);
        order.setSellerName(sellerInfo == null ? "" : sellerInfo.getName());
        order.setSellerCity(sellerInfo == null ? "" : sellerInfo.getCity());
        order.setSellerNip(sellerInfo == null ? "" : sellerInfo.getNip());
        order.setBuyerName(buyerInfo == null ? "" : buyerInfo.getName());
        order.setBuyerLegalName(buyerInfo == null ? "" : buyerInfo.getLegalName());
        order.setBuyerNip(buyerInfo == null ? "" : buyerInfo.getNip());
        order.setBuyerAddress(buyerInfo == null ? "" : buyerInfo.getAddress());
        order.setPaymentWindowHours((short) risk.paymentWindowHours());
        order.setPaymentDueAt(now.plus(Duration.ofHours(risk.paymentWindowHours())));
        order.setRiskTier(risk.effectiveTier());
        order.setRiskReview(review);
        order.setRfqId(rfqId);
        order.setRfqNumber(rfqNumber);
        order.setRfqAwardId(awardId);
        lines.forEach(order::addLine);
        orders.save(order);

        OrderSagaEn s = OrderSagaEn.start(order.getId(), review ? SagaStep.RISK_REVIEW : SagaStep.RESERVING, null, now);
        s.setExpectedInvoiceKinds(String.join(",", OrderSagaOrchestrator.expectedInvoiceKinds(order)));
        if (review) {
            s.setDeadlineAt(now.plus(props.riskReviewTimeout()));
            sagas.save(s);
            riskReviews.hold(order, risk, buyerRisk);
        } else {
            saga.startReservation(order, s);
        }
        log.info("order {} created from RFQ {} award {} (seller {})", order.getOrderNumber(), rfqNumber, awardId, seller);
    }

    /**
     * GTIN of an award line: {@code lines[].gtin} of RfqAwarded v2 (the master product's GTIN), else the GTIN of the
     * offer's master product in the catalog, else empty (column is NOT NULL; the UI shows "—"). Never the seller SKU.
     */
    static String gtin(JsonNode line, OfferInfo catalogOffer) {
        String gtin = Json.str(line, "gtin");
        if (gtin != null && !gtin.isBlank()) return gtin.trim();
        if (catalogOffer != null && catalogOffer.gtin() != null && !catalogOffer.gtin().isBlank()) {
            return catalogOffer.gtin();
        }
        return "";
    }

    /** Best-effort catalog lookup for lines whose event carries no GTIN (older producers); empty on failure. */
    /**
     * Catalog snapshot of the award's offers: GTIN fallback, category and cost estimate of the line, weight and
     * pickup warehouse for the delivery quote. Prices always stay the awarded ones. Empty when inventory is down.
     */
    private Map<String, OfferInfo> catalogOffers(JsonNode lines, UUID buyer) {
        List<String> ids = new ArrayList<>();
        for (JsonNode l : lines) {
            String offerId = Json.str(l, "offerId");
            if (offerId != null) ids.add(offerId);
        }
        if (ids.isEmpty()) return Map.of();
        try {
            return catalog.findOffers(ids, buyer);
        } catch (RuntimeException e) {
            log.info("catalog lookup for RFQ award lines failed ({})", e.getMessage());
            return Map.of();
        }
    }

    private Instant[] window(JsonNode root, JsonNode award) {
        JsonNode w = award.has("deliveryWindow") ? award.path("deliveryWindow") : root.path("deliveryWindow");
        Instant from = Json.instant(w, "from");
        Instant to = Json.instant(w, "to");
        if (from != null && to != null) return new Instant[] {from, to};
        String date = Json.str(award, "requiredBy") != null ? Json.str(award, "requiredBy")
                : Json.str(root, "requiredBy") != null ? Json.str(root, "requiredBy") : Json.str(root, "requestedDeliveryDate");
        LocalDate d;
        if (date != null) {
            d = LocalDate.parse(date.substring(0, 10));
        } else {
            d = LocalDate.now(clock.withZone(NexlifyTime.ZONE)).plusDays(2);
            while (d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY) d = d.plusDays(1);
        }
        return new Instant[] {d.atTime(8, 0).atZone(NexlifyTime.ZONE).toInstant(),
                d.atTime(16, 0).atZone(NexlifyTime.ZONE).toInstant()};
    }
}
