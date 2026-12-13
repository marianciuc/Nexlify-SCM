package com.marianciuc.nexifly.orders.checkout;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantGuard;
import com.marianciuc.nexifly.orders.config.OrdersProperties;
import com.marianciuc.nexifly.orders.delivery.DeliveryQuoteService;
import com.marianciuc.nexifly.orders.directory.CompanyDirectory;
import com.marianciuc.nexifly.orders.domain.OrderErrors;
import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.SagaStep;
import com.marianciuc.nexifly.orders.domain.entity.CheckoutGroupEn;
import com.marianciuc.nexifly.orders.domain.entity.CompanyDirectoryEn;
import com.marianciuc.nexifly.orders.domain.entity.DeliveryQuoteEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderLineEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderSagaEn;
import com.marianciuc.nexifly.orders.order.OrderViewMapper;
import com.marianciuc.nexifly.orders.pricing.OfferInfo;
import com.marianciuc.nexifly.orders.pricing.PricedLine;
import com.marianciuc.nexifly.orders.pricing.PricingService;
import com.marianciuc.nexifly.orders.repository.CheckoutGroupRepository;
import com.marianciuc.nexifly.orders.repository.CompanyRiskRepository;
import com.marianciuc.nexifly.orders.repository.OrderRepository;
import com.marianciuc.nexifly.orders.repository.OrderSagaRepository;
import com.marianciuc.nexifly.orders.risk.RiskPolicy;
import com.marianciuc.nexifly.orders.risk.RiskReviewService;
import com.marianciuc.nexifly.orders.saga.OrderSagaOrchestrator;
import com.marianciuc.nexifly.orders.sourcing.CheckoutSourcing;
import com.marianciuc.nexifly.orders.sourcing.SourcingCatalog;
import com.marianciuc.nexifly.orders.web.Views;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Checkout (ADR-009, note 08 §4/§4.1): server prices, split per seller, delivery quote per seller, RiskPolicy,
 * one transaction creating the checkout group, N orders, N sagas and the outbox rows. Idempotent by
 * {@code (buyer, Idempotency-Key)}: the same body returns the same orders, a different body → 409.
 */
@Service
public class CheckoutService {

    private static final Set<String> NOT_VERIFIED = Set.of("NOT_VERIFIED", "PENDING", "REJECTED", "BLOCKED");

    private final PricingService pricing;
    private final DeliveryQuoteService delivery;
    private final CompanyDirectory directory;
    private final CompanyRiskRepository risks;
    private final CheckoutGroupRepository groups;
    private final OrderRepository orders;
    private final OrderSagaRepository sagas;
    private final OrderSagaOrchestrator saga;
    private final RiskReviewService riskReviews;
    private final OrderViewMapper views;
    private final OrdersProperties props;
    private final TenantGuard guard;
    private final Clock clock;
    private final CheckoutSourcing sourcing;
    /** Short write transaction of {@link #place} (set by Spring; the constructor shape is frozen by ArchUnit). */
    private TransactionTemplate tx;

    public CheckoutService(PricingService pricing, DeliveryQuoteService delivery, CompanyDirectory directory,
                           CompanyRiskRepository risks, CheckoutGroupRepository groups, OrderRepository orders,
                           OrderSagaRepository sagas, OrderSagaOrchestrator saga, RiskReviewService riskReviews,
                           OrderViewMapper views, OrdersProperties props, TenantGuard guard, Clock clock,
                           CheckoutSourcing sourcing) {
        this.sourcing = sourcing;
        this.pricing = pricing;
        this.delivery = delivery;
        this.directory = directory;
        this.risks = risks;
        this.groups = groups;
        this.orders = orders;
        this.sagas = sagas;
        this.saga = saga;
        this.riskReviews = riskReviews;
        this.views = views;
        this.props = props;
        this.guard = guard;
        this.clock = clock;
    }

    @Autowired
    void setTransactionManager(PlatformTransactionManager transactionManager) {
        this.tx = new TransactionTemplate(transactionManager);
    }

    public record LineInput(String offerId, int quantity) {
    }

    /** @param requiredBy optional desired delivery date (ISO), filters sourcing options (vault 39 §2.1, BL-57) */
    public record QuoteRequest(List<LineInput> lines, String locationId, String requiredBy) {
        public QuoteRequest(List<LineInput> lines, String locationId) {
            this(lines, locationId, null);
        }
    }

    public record PlaceOrdersRequest(String locationId, List<LineInput> lines, Map<String, String> windows,
                                     List<String> quoteIds, Boolean acceptChangedQuote, String requiredBy) {
        public PlaceOrdersRequest(String locationId, List<LineInput> lines, Map<String, String> windows,
                                  List<String> quoteIds, Boolean acceptChangedQuote) {
            this(locationId, lines, windows, quoteIds, acceptChangedQuote, null);
        }
    }

    private static LocalDate requiredBy(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return LocalDate.parse(raw.length() > 10 ? raw.substring(0, 10) : raw);
        } catch (java.time.format.DateTimeParseException e) {
            throw OrderErrors.unprocessable(OrderErrors.DELIVERY_DATE_UNREACHABLE, "requiredBy is not an ISO date");
        }
    }

    /** Drop-off for sourcing distances; a lookup failure only means "no geo" (never blocks a quote). */
    private Views.DeliveryLocation lookupLocation(UUID buyer, String locationId) {
        if (locationId == null || locationId.isBlank()) return null;
        try {
            return directory.location(buyer, locationId);
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------------------------- quote

    /**
     * Not {@code @Transactional}: a quote is mostly remote calls (inventory pricing and sourcing, users location,
     * logistic quote per seller); an enclosing transaction held a pooled connection through all of them, so slow
     * neighbours drained the orders pool and plain order reads queued behind quotes (PERF-API, NFR-001). The DB work
     * is one agreements read and one insert per seller quote, each in its repository's own transaction; a quote row is
     * a self-contained, expiring record, so no cross-row atomicity is lost.
     */
    public Views.CheckoutQuote quote(CurrentUser user, QuoteRequest req) {
        UUID buyer = user.companyId();
        List<PricedLine> priced = pricing.price(buyer, toInput(req.lines()));
        Map<UUID, List<PricedLine>> bySeller = groupBySeller(priced);
        LocalDate requiredBy = requiredBy(req.requiredBy());
        Views.DeliveryLocation location = lookupLocation(buyer, req.locationId());
        Map<UUID, List<SourcingCatalog.Candidate>> options = sourcing.options(priced, location);
        List<Views.SellerDeliveryQuote> quotes = new ArrayList<>();
        BigDecimal goodsNet = BigDecimal.ZERO;
        BigDecimal deliveryNet = BigDecimal.ZERO;
        BigDecimal vat = BigDecimal.ZERO;
        for (Map.Entry<UUID, List<PricedLine>> e : bySeller.entrySet()) {
            List<PricedLine> lines = e.getValue();
            OfferInfo any = lines.getFirst().offer();
            // WS-6 §5.12: a cart group may be carried by the seller's own fleet
            DeliveryQuoteEn q = DeliveryQuoteService.cartGroup(() -> sourcing.quote(buyer, e.getKey(),
                    req.locationId(), location, lines, options.get(e.getKey()), requiredBy));
            quotes.add(delivery.view(q, any.sellerName(), any.sellerCity(), lines.size()));
            Totals t = totals(lines, q.getPriceNet());
            goodsNet = goodsNet.add(t.goodsNet);
            deliveryNet = deliveryNet.add(q.getPriceNet());
            vat = vat.add(t.vat);
        }
        BigDecimal totalNet = goodsNet.add(deliveryNet);
        return new Views.CheckoutQuote(quotes, Views.money(goodsNet), Views.money(deliveryNet), Views.money(totalNet),
                Views.money(vat), Views.money(totalNet.add(vat)));
    }

    // ------------------------------------------------------------------------------------- place

    /**
     * Checkout (T1). Two phases so no pooled connection waits on a neighbour: the remote part (users location,
     * inventory pricing and sourcing, logistic quotes) runs outside any transaction — quote rows it stores are
     * self-contained and expire — and only the writes (checkout group, orders, saga start, outbox) run in one short
     * transaction. Before, one {@code @Transactional} held a connection through every remote call and a slow
     * dependency drained the orders pool for all order reads (PERF-API, NFR-001). The Idempotency-Key replay is
     * checked before the remote part and again inside the write transaction.
     */
    public PlaceResult place(CurrentUser user, PlaceOrdersRequest req, String idempotencyKey, String placedBy) {
        UUID buyer = user.companyId();
        String hash = hash(req);
        Optional<PlaceResult> replay = tx.execute(st -> replay(buyer, idempotencyKey, hash));
        if (replay.isPresent()) {
            return replay.get();
        }
        Optional<CompanyDirectoryEn> buyerInfo = directory.find(buyer);
        if (buyerInfo.isPresent() && NOT_VERIFIED.contains(buyerInfo.get().getStatus())) {
            throw OrderErrors.forbidden(OrderErrors.COMPANY_NOT_VERIFIED, "Buyer company is not verified");
        }
        if (req.locationId() == null || req.locationId().isBlank()) {
            throw OrderErrors.unprocessable(OrderErrors.GEO_MISSING, "Delivery location is required");
        }
        Views.DeliveryLocation location = directory.location(buyer, req.locationId());
        if (!location.hasGeo()) {
            throw OrderErrors.unprocessable(OrderErrors.GEO_MISSING, "Delivery location has no coordinates");
        }

        List<PricedLine> priced = pricing.price(buyer, toInput(req.lines()));
        Map<UUID, List<PricedLine>> bySeller = groupBySeller(priced);
        LocalDate requiredBy = requiredBy(req.requiredBy());
        Map<UUID, List<SourcingCatalog.Candidate>> options = null;

        // quotes: reuse the ones the buyer saw, re-quote expired/missing ones, 409 on a > 5 % change
        boolean accept = Boolean.TRUE.equals(req.acceptChangedQuote());
        Map<UUID, DeliveryQuoteEn> seen = new LinkedHashMap<>();
        for (String id : req.quoteIds() == null ? List.<String>of() : req.quoteIds()) {
            try {
                delivery.find(UUID.fromString(id)).filter(q -> q.getBuyerCompanyId().equals(buyer))
                        .ifPresent(q -> seen.put(q.getSellerCompanyId(), q));
            } catch (IllegalArgumentException ignored) {
                // not one of ours
            }
        }
        Map<UUID, DeliveryQuoteEn> chosen = new LinkedHashMap<>();
        List<DeliveryQuoteChangedException.Change> changes = new ArrayList<>();
        for (Map.Entry<UUID, List<PricedLine>> e : bySeller.entrySet()) {
            DeliveryQuoteEn old = seen.get(e.getKey());
            if (old != null && delivery.isValid(old) && old.getLocationId().equals(req.locationId())
                    && java.util.Objects.equals(old.getRequiredBy(), requiredBy)
                    && (old.getPreferredAllocation() == null || sameLines(old, e.getValue()))) {
                chosen.put(e.getKey(), old);
                continue;
            }
            if (options == null) options = sourcing.options(priced, location);
            List<SourcingCatalog.Candidate> candidates = options.get(e.getKey());
            DeliveryQuoteEn fresh = DeliveryQuoteService.cartGroup(() -> sourcing.quote(buyer, e.getKey(),
                    req.locationId(), location, e.getValue(), candidates, requiredBy));
            chosen.put(e.getKey(), fresh);
            if (old != null && !accept && changedBeyondTolerance(old.getPriceNet(), fresh.getPriceNet())) {
                changes.add(new DeliveryQuoteChangedException.Change(e.getKey().toString(),
                        e.getValue().getFirst().offer().sellerName(), Views.money(old.getPriceNet()),
                        Views.money(fresh.getPriceNet())));
            }
        }
        if (!changes.isEmpty()) {
            throw new DeliveryQuoteChangedException(changes);
        }

        return tx.execute(st -> replay(buyer, idempotencyKey, hash).orElseGet(() ->
                placeOrders(user, req, idempotencyKey, placedBy, buyer, hash, location, bySeller, chosen,
                        buyerInfo)));
    }

    /** A checkout group of this Idempotency-Key already exists: the same body replays it, another one is 409. */
    private Optional<PlaceResult> replay(UUID buyer, String idempotencyKey, String hash) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        Optional<CheckoutGroupEn> existing = groups.findByBuyerCompanyIdAndIdempotencyKey(buyer, idempotencyKey);
        if (existing.isEmpty()) {
            return Optional.empty();
        }
        if (!existing.get().getRequestHash().equals(hash)) {
            throw OrderErrors.conflict(OrderErrors.IDEMPOTENCY_CONFLICT,
                    "Idempotency-Key reused with a different request body");
        }
        return Optional.of(new PlaceResult(result(existing.get().getId()), false));
    }

    /** Write phase of {@link #place}; runs inside the caller's transaction. */
    private PlaceResult placeOrders(CurrentUser user, PlaceOrdersRequest req, String idempotencyKey, String placedBy,
                                    UUID buyer, String hash, Views.DeliveryLocation location,
                                    Map<UUID, List<PricedLine>> bySeller, Map<UUID, DeliveryQuoteEn> chosen,
                                    Optional<CompanyDirectoryEn> buyerInfo) {
        // risk per order (R4 rejects the whole checkout)
        RiskPolicy.BuyerRisk buyerRisk = risks.findById(buyer)
                .map(r -> new RiskPolicy.BuyerRisk(r.getTier(), r.getScore() == null ? null : r.getScore().intValue(),
                        r.getAgeDays(), r.getComputedAt()))
                .orElse(null);
        long unpaid = orders.countByBuyerCompanyIdAndStatusIn(buyer,
                EnumSet.of(OrderStatus.AWAITING_PAYMENT, OrderStatus.PAYMENT_FAILED));
        Instant now = clock.instant();

        CheckoutGroupEn group = new CheckoutGroupEn();
        group.setId(UUID.randomUUID());
        group.setBuyerCompanyId(buyer);
        group.setCreatedByUserId(user.userId());
        group.setIdempotencyKey(idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey);
        group.setRequestHash(hash);
        group.setCreatedAt(now);
        groups.save(group);

        for (Map.Entry<UUID, List<PricedLine>> e : bySeller.entrySet()) {
            createSellerOrder(new NewOrder(buyer, e.getKey(), user.userId(),
                    user.userId() == null ? "SYSTEM" : user.userId().toString(), placedBy, "CHECKOUT", group.getId(),
                    e.getValue(), chosen.get(e.getKey()), location,
                    req.windows() == null ? null : req.windows().get(e.getKey().toString()), buyerInfo.orElse(null),
                    buyerRisk, unpaid, null, Set.of()));
        }
        return new PlaceResult(result(group.getId()), true);
    }

    public record PlaceResult(Views.PlaceOrdersResult body, boolean created) {
    }

    /**
     * Everything one seller order needs; shared by checkout and the ERP import (note 08 T1/T2) so both create
     * orders through the same path (server prices, RiskPolicy, saga start).
     *
     * @param importFlags non-empty only for imports that need a buyer review (T2: DRAFT, no saga)
     */
    public record NewOrder(UUID buyer, UUID seller, UUID createdByUserId, String changedBy, String placedBy,
                           String source, UUID checkoutGroupId, List<PricedLine> lines, DeliveryQuoteEn quote,
                           Views.DeliveryLocation location, String windowInput, CompanyDirectoryEn buyerInfo,
                           RiskPolicy.BuyerRisk buyerRisk, long unpaid, String externalRef, Set<String> importFlags) {
    }

    /**
     * Creates and persists one order for one seller. RiskPolicy R4 → 422; manual review → DRAFT held for finance
     * (saga RISK_REVIEW); import review flags → DRAFT without saga (T2); otherwise SUBMITTED and the saga starts
     * (T1: outbox OrderSubmitted + ReserveStock). Must run inside the caller's transaction.
     */
    public OrderEn createSellerOrder(NewOrder n) {
        Instant now = clock.instant();
        List<PricedLine> lines = n.lines();
        DeliveryQuoteEn quote = n.quote();
        Totals t = totals(lines, quote.getPriceNet());
        OfferInfo sellerOffer = lines.getFirst().offer();
        RiskPolicy.Result risk = RiskPolicy.evaluate(n.buyerRisk(), n.unpaid(), t.totalGross,
                sellerOffer.sellerScore(), now);
        if (risk.decision() == RiskPolicy.Decision.REJECT) {
            throw OrderErrors.unprocessable(OrderErrors.ORDER_RISK_TOO_MANY_UNPAID,
                    "Too many unpaid orders (" + n.unpaid() + ") for risk tier " + risk.effectiveTier());
        }
        boolean review = risk.decision() == RiskPolicy.Decision.MANUAL_REVIEW;
        boolean importReview = n.importFlags() != null && !n.importFlags().isEmpty();
        directory.rememberSeller(sellerOffer);

        Views.DeliveryLocation location = n.location();
        OrderEn order = OrderEn.create(UUID.randomUUID(), saga.nextOrderNumber(now),
                review || importReview ? OrderStatus.DRAFT : OrderStatus.SUBMITTED, now, n.changedBy(), n.placedBy());
        order.setSource(n.source());
        order.setCheckoutGroupId(n.checkoutGroupId());
        order.setBuyerCompanyId(n.buyer());
        order.setSellerCompanyId(n.seller());
        order.setCreatedByUserId(n.createdByUserId());
        order.setPlacedBy(n.placedBy());
        order.setGoodsNet(t.goodsNet);
        order.setVatAmount(t.vat);
        order.setDeliveryPriceNet(quote.getPriceNet());
        order.setTotalGross(t.totalGross);
        order.setCommissionNet(pricing.orderCommission(lines));
        order.setDeliveryLocationId(location.id());
        order.setLocationName(location.name());
        order.setLocationAddress(location.address());
        order.setLocationCity(location.city());
        order.setLocationHasGeo(location.hasGeo());
        order.setLocationLat(location.lat());
        order.setLocationLon(location.lon());
        Instant[] window = delivery.resolveWindow(quote, n.windowInput());
        order.setDeliveryWindowFrom(window[0]);
        order.setDeliveryWindowTo(window[1]);
        order.setDeliveryQuoteId(quote.getId().toString());
        order.setQuoteSource(quote.isFallback() ? "FALLBACK" : "GRAPHHOPPER");
        order.setDeliveryMode(quote.getDeliveryMode());
        order.setSellerName(sellerOffer.sellerName());
        order.setSellerCity(sellerOffer.sellerCity());
        order.setSellerNip(sellerOffer.sellerNip());
        order.setSellerScore(sellerOffer.sellerScore());
        CompanyDirectoryEn b = n.buyerInfo();
        order.setBuyerName(b == null ? "" : b.getName());
        order.setBuyerLegalName(b == null ? "" : b.getLegalName());
        order.setBuyerNip(b == null ? "" : b.getNip());
        order.setBuyerAddress(b == null ? "" : (b.getAddress() + (b.getCity().isBlank() ? "" : ", " + b.getCity())));
        order.setPaymentWindowHours((short) risk.paymentWindowHours());
        order.setPaymentDueAt(now.plus(Duration.ofHours(risk.paymentWindowHours())));
        order.setRiskTier(risk.effectiveTier());
        order.setRiskReview(review);
        order.setExternalRef(n.externalRef());
        order.setImportFlags(importReview ? String.join(",", new java.util.TreeSet<>(n.importFlags())) : null);
        order.setPreferredAllocation(quote.getPreferredAllocation());
        int no = 1;
        for (PricedLine pl : lines) order.addLine(line(pl, no++));
        orders.save(order);

        if (review) {
            OrderSagaEn s = OrderSagaEn.start(order.getId(), SagaStep.RISK_REVIEW, null, now);
            s.setExpectedInvoiceKinds(String.join(",", OrderSagaOrchestrator.expectedInvoiceKinds(order)));
            s.setDeadlineAt(now.plus(props.riskReviewTimeout()));
            sagas.save(s);
            riskReviews.hold(order, risk, n.buyerRisk());
        } else if (!importReview) {
            OrderSagaEn s = OrderSagaEn.start(order.getId(), SagaStep.RESERVING, null, now);
            s.setExpectedInvoiceKinds(String.join(",", OrderSagaOrchestrator.expectedInvoiceKinds(order)));
            saga.startReservation(order, s);
        }
        return order;
    }

    // ------------------------------------------------------------------------------------- submit draft (T3)

    /**
     * T3 DRAFT → SUBMITTED (note 08 §3/§7 {@code POST /orders/{id}/submit}): the buyer submits an ERP import held
     * for review ({@code PRICE_MISMATCH}/{@code REVIEW}). Guard "as T1": the order is re-priced server-side
     * (catalog / price agreement, same quantities), delivery is re-quoted, RiskPolicy is evaluated again; the
     * review flags are cleared and the saga starts exactly as at checkout (outbox OrderSubmitted + ReserveStock).
     * A RiskPolicy manual review keeps the order in DRAFT, now held for finance (saga RISK_REVIEW). Foreign order →
     * 404; not a DRAFT, or a DRAFT already held for risk review (finance decides) → 409 ORDER_INVALID_TRANSITION.
     */
    @Transactional
    public Views.PurchaseOrder submitDraft(CurrentUser user, UUID orderId, String submittedBy) {
        OrderEn order = guard.requireOwned(orders.findById(orderId), OrderEn::getBuyerCompanyId);
        if (order.getStatus() != OrderStatus.DRAFT) {
            throw OrderErrors.conflict(OrderErrors.ORDER_INVALID_TRANSITION,
                    "Only a draft can be submitted (status " + order.getStatus() + ")");
        }
        if (order.isRiskReview()) {
            throw OrderErrors.conflict(OrderErrors.ORDER_INVALID_TRANSITION,
                    "Draft is held for risk review; finance decides");
        }
        UUID buyer = order.getBuyerCompanyId();
        Optional<CompanyDirectoryEn> buyerInfo = directory.find(buyer);
        if (buyerInfo.isPresent() && NOT_VERIFIED.contains(buyerInfo.get().getStatus())) {
            throw OrderErrors.forbidden(OrderErrors.COMPANY_NOT_VERIFIED, "Buyer company is not verified");
        }
        String locationId = order.getDeliveryLocationId();
        if (locationId == null || locationId.isBlank()) {
            throw OrderErrors.unprocessable(OrderErrors.GEO_MISSING, "Delivery location is required");
        }
        Views.DeliveryLocation location = directory.location(buyer, locationId);
        if (!location.hasGeo()) {
            throw OrderErrors.unprocessable(OrderErrors.GEO_MISSING, "Delivery location has no coordinates");
        }

        // server prices again (I2): the draft may be days old, prices/agreements may have changed
        List<OrderLineEn> current = order.getLines();
        List<PricedLine> priced = pricing.price(buyer, current.stream()
                .map(l -> new PricingService.LineInput(l.getOfferId(), l.getQuantity())).toList());
        if (priced.stream().anyMatch(p -> !p.offer().sellerId().equals(order.getSellerCompanyId()))) {
            throw OrderErrors.conflict(OrderErrors.ORDER_INVALID_TRANSITION, "An offer of the draft changed its seller");
        }
        // same sourcing as checkout (BL-57, vault 39 §2.1): ranked option → preferredAllocation, else ADR-012 quote
        DeliveryQuoteEn quote = sourcing.quoteSeller(buyer, order.getSellerCompanyId(), locationId, location, priced,
                null);
        Totals t = totals(priced, quote.getPriceNet());
        OfferInfo sellerOffer = priced.getFirst().offer();
        RiskPolicy.BuyerRisk buyerRisk = risks.findById(buyer)
                .map(r -> new RiskPolicy.BuyerRisk(r.getTier(), r.getScore() == null ? null : r.getScore().intValue(),
                        r.getAgeDays(), r.getComputedAt()))
                .orElse(null);
        long unpaid = orders.countByBuyerCompanyIdAndStatusIn(buyer,
                EnumSet.of(OrderStatus.AWAITING_PAYMENT, OrderStatus.PAYMENT_FAILED));
        Instant now = clock.instant();
        RiskPolicy.Result risk = RiskPolicy.evaluate(buyerRisk, unpaid, t.totalGross, sellerOffer.sellerScore(), now);
        if (risk.decision() == RiskPolicy.Decision.REJECT) {
            throw OrderErrors.unprocessable(OrderErrors.ORDER_RISK_TOO_MANY_UNPAID,
                    "Too many unpaid orders (" + unpaid + ") for risk tier " + risk.effectiveTier());
        }

        for (int i = 0; i < current.size(); i++) {
            reprice(current.get(i), priced.get(i));
        }
        order.setGoodsNet(t.goodsNet);
        order.setVatAmount(t.vat);
        order.setDeliveryPriceNet(quote.getPriceNet());
        order.setTotalGross(t.totalGross);
        order.setCommissionNet(pricing.orderCommission(priced));
        order.setLocationName(location.name());
        order.setLocationAddress(location.address());
        order.setLocationCity(location.city());
        order.setLocationHasGeo(location.hasGeo());
        order.setLocationLat(location.lat());
        order.setLocationLon(location.lon());
        Instant[] window = delivery.resolveWindow(quote, null);
        order.setDeliveryWindowFrom(window[0]);
        order.setDeliveryWindowTo(window[1]);
        order.setDeliveryQuoteId(quote.getId().toString());
        order.setQuoteSource(quote.isFallback() ? "FALLBACK" : "GRAPHHOPPER");
        order.setSellerScore(sellerOffer.sellerScore());
        order.setPaymentWindowHours((short) risk.paymentWindowHours());
        order.setRiskTier(risk.effectiveTier());
        order.setImportFlags(null);
        order.setPreferredAllocation(quote.getPreferredAllocation());
        directory.rememberSeller(sellerOffer);

        OrderSagaEn s = sagas.findById(order.getId()).orElseGet(() -> OrderSagaEn.start(order.getId(),
                SagaStep.RESERVING, null, now));
        s.setExpectedInvoiceKinds(String.join(",", OrderSagaOrchestrator.expectedInvoiceKinds(order)));
        if (risk.decision() == RiskPolicy.Decision.MANUAL_REVIEW) {
            // T1 guard outcome "manual review": stays DRAFT, now in the finance queue (PF-09)
            order.setRiskReview(true);
            orders.save(order);
            s.moveTo(SagaStep.RISK_REVIEW, now.plus(props.riskReviewTimeout()), now);
            sagas.save(s);
            riskReviews.hold(order, risk, buyerRisk);
            return views.purchase(order);
        }
        String by = submittedBy == null || submittedBy.isBlank()
                ? (user.userId() == null ? "SYSTEM" : user.userId().toString()) : submittedBy;
        saga.transition(order, order.submit(now, user.userId() == null ? "SYSTEM" : user.userId().toString(), by));
        order.setPaymentDueAt(now.plus(Duration.ofHours(risk.paymentWindowHours())));
        saga.startReservation(order, s);
        return views.purchase(order);
    }

    private static void reprice(OrderLineEn l, PricedLine pl) {
        l.setProductName(pl.offer().productName());
        l.setGtin(pl.offer().gtin());
        l.setUnit(pl.offer().unit());
        l.setUnitPriceNet(pl.unitPriceNet());
        l.setPriceSource(pl.priceSource());
        l.setVatRate(pl.vatRate());
        l.setLineNet(pl.lineNet());
        l.setLineVat(pl.lineVat());
        l.setCommissionRatePct(pl.commissionRatePct());
        l.setCommissionNet(pl.commissionNet());
        l.setUnitCostEstimate(pl.offer().unitCostEstimate());
        if (pl.offer().categoryId() != null) l.setCategoryId(pl.offer().categoryId());
    }

    @Transactional(readOnly = true)
    public List<Views.PurchaseOrder> groupOrders(UUID buyer, UUID groupId) {
        CheckoutGroupEn group = groups.findById(groupId).filter(g -> g.getBuyerCompanyId().equals(buyer))
                .orElseThrow(OrderErrors::orderNotFound);
        return orders.findByCheckoutGroupIdOrderByOrderNumberAsc(group.getId()).stream().map(views::purchase).toList();
    }

    // ------------------------------------------------------------------------------------- helpers

    private Views.PlaceOrdersResult result(UUID groupId) {
        return new Views.PlaceOrdersResult(groupId.toString(),
                orders.findByCheckoutGroupIdOrderByOrderNumberAsc(groupId).stream().map(views::purchase).toList());
    }

    public record Totals(BigDecimal goodsNet, BigDecimal vat, BigDecimal totalGross) {
    }

    /** I3: totalGross = Σ(lineNet + lineVat) + delivery × 1.23, rounded per line HALF_UP. */
    public static Totals totals(List<PricedLine> lines, BigDecimal deliveryNet) {
        BigDecimal goodsNet = lines.stream().map(PricedLine::lineNet).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal goodsVat = lines.stream().map(PricedLine::lineVat).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal deliveryVat = PricingService.vat(deliveryNet, PricingService.VAT_23);
        BigDecimal vat = goodsVat.add(deliveryVat).setScale(2, RoundingMode.HALF_UP);
        return new Totals(goodsNet.setScale(2, RoundingMode.HALF_UP), vat,
                goodsNet.add(deliveryNet).add(vat).setScale(2, RoundingMode.HALF_UP));
    }

    /** A reused sourced quote must allocate exactly the lines being ordered now (else it is re-quoted). */
    private boolean sameLines(DeliveryQuoteEn q, List<PricedLine> lines) {
        Map<String, Integer> need = new TreeMap<>();
        lines.forEach(l -> need.merge(l.offer().id(), l.quantity(), Integer::sum));
        Map<String, Integer> got = new TreeMap<>();
        delivery.preferredAllocation(q).forEach(a -> got.merge(a.offerId(), a.qty(), Integer::sum));
        return need.equals(got);
    }

    private boolean changedBeyondTolerance(BigDecimal oldPrice, BigDecimal newPrice) {
        if (oldPrice.signum() == 0) return newPrice.signum() != 0;
        BigDecimal pct = newPrice.subtract(oldPrice).abs().multiply(new BigDecimal("100"))
                .divide(oldPrice, 4, RoundingMode.HALF_UP);
        return pct.compareTo(props.quoteChangeTolerancePct()) > 0;
    }

    private static OrderLineEn line(PricedLine pl, int no) {
        OrderLineEn l = new OrderLineEn();
        l.setId(UUID.randomUUID());
        l.setLineNo(no);
        l.setOfferId(pl.offer().id());
        l.setMasterProductId(pl.offer().masterProductId());
        l.setProductName(pl.offer().productName());
        l.setGtin(pl.offer().gtin());
        l.setQuantity(pl.quantity());
        l.setUnit(pl.offer().unit());
        l.setUnitPriceNet(pl.unitPriceNet());
        l.setPriceSource(pl.priceSource());
        l.setVatRate(pl.vatRate());
        l.setLineNet(pl.lineNet());
        l.setLineVat(pl.lineVat());
        l.setCommissionRatePct(pl.commissionRatePct());
        l.setCommissionNet(pl.commissionNet());
        l.setUnitCostEstimate(pl.offer().unitCostEstimate());
        l.setCategoryId(pl.offer().categoryId());
        return l;
    }

    private static Map<UUID, List<PricedLine>> groupBySeller(List<PricedLine> priced) {
        return priced.stream().collect(Collectors.groupingBy(p -> p.offer().sellerId(), LinkedHashMap::new,
                Collectors.toList()));
    }

    private static List<PricingService.LineInput> toInput(List<LineInput> lines) {
        return lines == null ? List.of()
                : lines.stream().map(l -> new PricingService.LineInput(l.offerId(), l.quantity())).toList();
    }

    private static String hash(PlaceOrdersRequest req) {
        TreeMap<String, Integer> lines = new TreeMap<>();
        if (req.lines() != null) req.lines().forEach(l -> lines.merge(String.valueOf(l.offerId()), l.quantity(), Integer::sum));
        String canonical = req.locationId() + "|" + lines + "|"
                + new TreeMap<>(req.windows() == null ? Map.of() : req.windows()) + "|"
                + (req.quoteIds() == null ? List.of() : req.quoteIds().stream().sorted().toList()) + "|"
                + Boolean.TRUE.equals(req.acceptChangedQuote())
                + (req.requiredBy() == null || req.requiredBy().isBlank() ? "" : "|" + req.requiredBy());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
