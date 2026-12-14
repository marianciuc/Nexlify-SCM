package com.marianciuc.nexifly.rfq.service;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.rfq.domain.Award;
import com.marianciuc.nexifly.rfq.domain.Bid;
import com.marianciuc.nexifly.rfq.domain.Cents;
import com.marianciuc.nexifly.rfq.domain.Counter;
import com.marianciuc.nexifly.rfq.domain.DeliveryEstimator;
import com.marianciuc.nexifly.rfq.domain.Directory.Company;
import com.marianciuc.nexifly.rfq.domain.Directory.Offer;
import com.marianciuc.nexifly.rfq.domain.Directory.Product;
import com.marianciuc.nexifly.rfq.domain.Rfq;
import com.marianciuc.nexifly.rfq.store.DirectoryStore;
import com.marianciuc.nexifly.rfq.store.RfqStore;
import com.marianciuc.nexifly.rfq.web.Dto;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Seller side of tenders: SCR-217…221 (board, Q&A, bids, counter-offers). Competitors are never visible. */
@Service
public class SellerRfqService {

    static final Duration MIN_VALIDITY_AFTER_DEADLINE = Duration.ofDays(7);
    static final double MIN_MARGIN_PCT = 5;

    private final RfqStore store;
    private final DirectoryStore directory;
    private final RfqViews views;
    private final RfqEvents events;
    private final Clock clock;
    private final DeliveryQuotes deliveryQuotes;

    @Autowired
    public SellerRfqService(RfqStore store, DirectoryStore directory, RfqViews views, RfqEvents events, Clock clock,
                            DeliveryQuotes deliveryQuotes) {
        this.store = store;
        this.directory = directory;
        this.views = views;
        this.events = events;
        this.clock = clock;
        this.deliveryQuotes = deliveryQuotes;
    }

    /** Estimator-only delivery quotes (unit tests). */
    public SellerRfqService(RfqStore store, DirectoryStore directory, RfqViews views, RfqEvents events, Clock clock) {
        this(store, directory, views, events, clock, DeliveryQuotes.estimatorOnly());
    }

    /** What the seller needs to judge visibility and matches. */
    record SellerScope(Company company, Set<String> categories, Set<UUID> bidRfqs, List<Offer> offers,
                       Map<UUID, Product> products) {
    }

    SellerScope scope(UUID seller) {
        Company company = directory.companyOrUnknown(seller);
        List<Offer> offers = directory.offersOfSeller(seller);
        Map<UUID, Product> products = directory.products(offers.stream().map(Offer::masterProductId)
                .filter(Objects::nonNull).collect(Collectors.toSet()));
        Set<UUID> bidRfqs = store.bidsOfSeller(seller).stream().map(Bid::getRfqId).collect(Collectors.toSet());
        return new SellerScope(company, views.sellerCategories(company), bidRfqs, offers, products);
    }

    private boolean visible(Rfq rfq, UUID seller, SellerScope s) {
        return RfqViews.visibleToSeller(rfq, seller, s.categories(), s.bidRfqs().contains(rfq.getId()));
    }

    // ================================================================== board

    /** SCR-217: open tenders from my categories and invitations, invitations first, nearest deadline first. */
    @Transactional(readOnly = true)
    public List<Dto.SellerRfq> board(UUID seller) {
        Instant now = clock.instant();
        SellerScope s = scope(seller);
        return store.publicRfqs().stream()
                .filter(r -> Rfq.PUBLISHED.equals(r.getStatus()) && r.getDeadline() != null && r.getDeadline().isAfter(now))
                .filter(r -> visible(r, seller, s))
                .sorted(Comparator.comparing((Rfq r) -> !r.getInvitedSellerIds().contains(seller.toString()))
                        .thenComparing(Rfq::getDeadline))
                .map(r -> views.sellerView(r, seller, s.offers(), s.products())).toList();
    }

    /** All tenders I can see (board + closed ones I bid on), for deadlines in SCR-220. */
    @Transactional(readOnly = true)
    public List<Dto.SellerRfq> all(UUID seller) {
        SellerScope s = scope(seller);
        return store.publicRfqs().stream().filter(r -> visible(r, seller, s))
                .map(r -> views.sellerView(r, seller, s.offers(), s.products())).toList();
    }

    @Transactional(readOnly = true)
    public Dto.SellerRfqBoardSummary summary(UUID seller) {
        Instant since = clock.instant().minus(Duration.ofDays(30));
        List<Bid> bids = store.bidsOfSeller(seller);
        int submitted30d = (int) bids.stream().filter(b -> !Bid.DRAFT.equals(b.getStatus()) && b.getSubmittedAt() != null
                && b.getSubmittedAt().isAfter(since)).count();
        long decided = bids.stream().filter(b -> Set.of(Bid.ACCEPTED, Bid.PARTIALLY_ACCEPTED, Bid.REJECTED)
                .contains(b.getStatus())).count();
        long won = bids.stream().filter(b -> Bid.ACCEPTED.equals(b.getStatus())
                || Bid.PARTIALLY_ACCEPTED.equals(b.getStatus())).count();
        List<Award> awards = store.awardsOfSeller(seller).stream().filter(a -> !Award.FAILED.equals(a.getStatus())).toList();
        int wonLines = awards.stream().mapToInt(a -> a.getLines().size()).sum();
        long wonValue = awards.stream().mapToLong(a -> Cents.of(a.getGoodsNet())).sum();
        double winRate = decided == 0 ? 0 : Math.round(won * 1000.0 / decided) / 10.0;
        return new Dto.SellerRfqBoardSummary(submitted30d, winRate, wonLines, Cents.str(wonValue));
    }

    @Transactional(readOnly = true)
    public Dto.SellerRfq get(Rfq rfq, UUID seller) {
        SellerScope s = scope(seller);
        if (!visible(rfq, seller, s)) {
            throw Errors.notFound("RFQ");
        }
        return views.sellerView(rfq, seller, s.offers(), s.products());
    }

    @Transactional
    public void askQuestion(UUID seller, UUID rfqId, String text, String lineId) {
        Rfq rfq = store.findRfqForUpdate(rfqId).orElseThrow(() -> Errors.notFound("RFQ"));
        SellerScope s = scope(seller);
        if (!visible(rfq, seller, s)) {
            throw Errors.notFound("RFQ");
        }
        if (!Rfq.PUBLISHED.equals(rfq.getStatus())) {
            throw Errors.conflict("RFQ_NOT_OPEN", "Questions are possible until the deadline");
        }
        if (text == null || text.isBlank()) {
            throw Errors.unprocessable("VALIDATION_ERROR", "Question must not be empty");
        }
        if (lineId != null && rfq.line(lineId) == null) {
            throw Errors.unprocessable("VALIDATION_ERROR", "Unknown line " + lineId);
        }
        Instant now = clock.instant();
        Rfq.Question q = new Rfq.Question();
        q.setId(UUID.randomUUID().toString());
        q.setLineId(lineId);
        q.setText(text.trim());
        q.setAuthor(s.company().displayName());
        q.setAuthorCompanyId(seller);
        q.setAskedAt(now);
        rfq.getQuestions().add(q);
        rfq.setUpdatedAt(now);
        store.updateRfq(rfq);
    }

    // ================================================================== bids

    @Transactional(readOnly = true)
    public List<Dto.SellerBid> myBids(UUID seller) {
        List<Bid> bids = store.bidsOfSeller(seller);
        Map<UUID, Rfq> rfqs = store.rfqsByIds(bids.stream().map(Bid::getRfqId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Rfq::getId, Function.identity()));
        Map<UUID, Company> buyers = directory.companies(rfqs.values().stream().map(Rfq::getBuyerCompanyId)
                .collect(Collectors.toSet()));
        Instant now = clock.instant();
        return bids.stream().filter(b -> rfqs.containsKey(b.getRfqId())).map(b -> {
            Rfq rfq = rfqs.get(b.getRfqId());
            return views.sellerBid(b, rfq, buyers.getOrDefault(rfq.getBuyerCompanyId(),
                    Company.unknown(rfq.getBuyerCompanyId())), openCounter(b, now));
        }).toList();
    }

    private Counter openCounter(Bid b, Instant now) {
        return b.getCounterId() == null ? null
                : store.findCounter(b.getCounterId()).filter(c -> c.openAt(now)).orElse(null);
    }

    /** SCR-219 Wyślij ofertę / Zapisz szkic: creates or revises my (single) bid for the tender (I1–I8). */
    @Transactional
    public Dto.SellerBid saveBid(CurrentUser user, UUID rfqId, Dto.SaveBidPayload payload) {
        UUID seller = user.companyId();
        Rfq rfq = store.findRfqForUpdate(rfqId).orElseThrow(() -> Errors.notFound("RFQ"));
        SellerScope s = scope(seller);
        if (!visible(rfq, seller, s)) {
            throw Errors.notFound("RFQ");
        }
        Instant now = clock.instant();
        if (!Rfq.PUBLISHED.equals(rfq.getStatus()) || rfq.getDeadline() == null || !rfq.getDeadline().isAfter(now)) {
            throw Errors.conflict("RFQ_NOT_OPEN", "The tender is not open for bids");
        }
        boolean submit = Boolean.TRUE.equals(payload.submit());
        if (submit && (!user.hasCapability("SELL") || !s.company().verified())) {
            throw Errors.forbidden("COMPANY_NOT_VERIFIED", "Only a verified selling company can bid");
        }
        if (submit && s.company().blocked()) {
            throw Errors.unprocessable("SELLER_BLOCKED", s.company().displayName());
        }
        Bid bid = store.findBid(rfq.getId(), seller).orElse(null);
        if (bid != null && !Set.of(Bid.DRAFT, Bid.SUBMITTED, Bid.WITHDRAWN).contains(bid.getStatus())) {
            throw Errors.conflict("BID_NOT_EDITABLE", "Bid in status " + bid.getStatus() + " cannot be changed");
        }
        Map<UUID, Offer> offers = s.offers().stream().collect(Collectors.toMap(Offer::id, Function.identity()));
        List<Bid.Line> lines = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Dto.BidLinePayload in : Objects.requireNonNullElse(payload.lines(), List.<Dto.BidLinePayload>of())) {
            Rfq.RfqLine rl = rfq.line(in.rfqLineId());
            if (rl == null || !seen.add(rl.getId())) {
                throw Errors.unprocessable("BID_OFFER_INVALID", "Unknown or duplicate line " + in.rfqLineId());
            }
            lines.add(bidLine(rfq, rl, in, offers, s, submit));
        }
        if (submit && lines.stream().noneMatch(Bid.Line::offered)) {
            throw Errors.unprocessable("BID_OFFER_INVALID", "No lines");
        }
        Instant validUntil = payload.validUntil();
        if (submit) {
            Instant min = rfq.getDeadline().plus(MIN_VALIDITY_AFTER_DEADLINE);
            if (validUntil == null) {
                validUntil = min;
            } else if (validUntil.isBefore(min.minus(Duration.ofHours(1)))) {
                throw Errors.unprocessable("BID_VALIDITY_TOO_SHORT", "The bid must stay valid 7 days after the deadline");
            }
        }
        if (bid == null) {
            bid = new Bid();
            bid.setId(UUID.randomUUID());
            bid.setRfqId(rfq.getId());
            bid.setSellerCompanyId(seller);
            bid.setCreatedBy(user.userId());
            bid.setCreatedAt(now);
        }
        bid.setLines(lines);
        bid.setValidUntil(validUntil);
        bid.setWarehouseId(Objects.requireNonNullElse(payload.warehouseId(), ""));
        bid.setNotes(Objects.requireNonNullElse(payload.notes(), "").trim());
        Company buyer = directory.companyOrUnknown(rfq.getBuyerCompanyId());
        bid.setDelivery(delivery(rfq, bid, s.company(), buyer, lines, submit));
        bid.setUpdatedAt(now);
        if (submit) {
            bid.setStatus(Bid.SUBMITTED);
            bid.setRevision(bid.getRevision() + 1);
            bid.setSubmittedAt(now);
        } else if (bid.getStatus() == null || Bid.WITHDRAWN.equals(bid.getStatus())) {
            bid.setStatus(Bid.DRAFT);
        }
        store.saveBid(bid);
        if (submit) {
            store.saveBidRevision(bid);
            long goods = lines.stream().filter(Bid.Line::offered)
                    .mapToLong(l -> Cents.times(Cents.of(l.effectivePrice()), l.getQuantity())).sum();
            events.bidSubmitted(rfq, bid, goods);
        }
        return views.sellerBid(bid, rfq, buyer, null);
    }

    /**
     * Note 23 §4.1: a submitted bid is quoted by logistic (estimator when unavailable, {@code estimated = true}); a
     * draft save keeps the local estimate so autosaves do not create logistic quotes.
     */
    private Bid.Delivery delivery(Rfq rfq, Bid bid, Company seller, Company buyer, List<Bid.Line> lines,
                                  boolean submit) {
        List<DeliveryQuotes.Line> offered = lines.stream().filter(Bid.Line::offered)
                .map(l -> new DeliveryQuotes.Line(l.getRfqLineId(), l.effectiveOfferId(), l.getQuantity(),
                        Cents.times(Cents.of(l.effectivePrice()), l.getQuantity()))).toList();
        if (!submit) {
            return DeliveryEstimator.quote(seller.city(), BuyerRfqService.deliveryCity(buyer), offered.stream()
                    .map(l -> new DeliveryEstimator.LineValue(l.rfqLineId(), l.value())).toList());
        }
        return deliveryQuotes.quote(new DeliveryQuotes.Request(seller, buyer, bid.getWarehouseId(),
                rfq.getDeliveryLocationId(), offered));
    }

    private Bid.Line bidLine(Rfq rfq, Rfq.RfqLine rl, Dto.BidLinePayload in, Map<UUID, Offer> offers, SellerScope s,
                             boolean submit) {
        Bid.Line line = new Bid.Line();
        line.setRfqLineId(rl.getId());
        line.setSkipped(Boolean.TRUE.equals(in.skipped()));
        line.setOfferId(in.offerId());
        line.setQuantity(RfqViews.qty(in.quantity()));
        line.setLeadTimeDays(in.leadTimeDays() == null ? 0 : Math.max(0, in.leadTimeDays()));
        String price = Cents.normalize(in.unitPrice());
        line.setUnitPrice(price == null ? "0.00" : price);
        Bid.Substitute sub = in.substitute();
        if (sub != null) {
            String subPrice = Cents.normalize(sub.unitPrice());
            sub = new Bid.Substitute(sub.offerId(), sub.name(), sub.sku(), sub.reason(), subPrice == null ? "0.00" : subPrice);
        }
        line.setSubstitute(sub);
        Offer offer = offers.get(RfqViews.uuid(line.effectiveOfferId()));
        Product product = offer == null ? null : s.products().get(offer.masterProductId());
        line.setProductId(offer == null || offer.masterProductId() == null ? null : offer.masterProductId().toString());
        line.setProductName(product == null ? null : product.name());
        line.setName(product != null ? product.name() : rl.getName());
        if (line.isSkipped()) {
            line.setQuantity(BigDecimal.ZERO);
            return line;
        }
        if (!submit) {
            return line;
        }
        if (sub != null) {
            if (!rfq.isSubstitutesAllowed()) {
                throw Errors.unprocessable("ALTERNATIVE_NOT_ALLOWED", rl.getId());
            }
            if (sub.reason() == null || sub.reason().isBlank()) {
                throw Errors.unprocessable("ALTERNATIVE_REASON_REQUIRED", rl.getId());
            }
        }
        String offerId = line.effectiveOfferId();
        if (offerId == null || offerId.isBlank()) {
            throw Errors.unprocessable("BID_OFFER_INVALID", "Line without offer: " + rl.getId());
        }
        // offers come from the inventory projection; an id we have not seen yet is accepted only when the
        // projection knows no offer of this seller at all (projection lag) — the orders service re-validates.
        if (offer == null && !s.offers().isEmpty()) {
            throw Errors.unprocessable("BID_OFFER_INVALID", "Unknown offer " + offerId);
        }
        if (offer != null && !offer.active()) {
            throw Errors.unprocessable("BID_OFFER_NOT_ACTIVE", offer.sku());
        }
        if (offer != null && sub == null && !rl.descriptive() && rl.getMasterProductId() != null
                && offer.masterProductId() != null && !rl.getMasterProductId().equals(offer.masterProductId().toString())) {
            throw Errors.unprocessable("BID_OFFER_INVALID", "Offer is for another product (use a substitute): " + rl.getId());
        }
        if (line.getQuantity().signum() <= 0 || line.getQuantity().compareTo(rl.getQuantity()) > 0
                || Cents.of(line.effectivePrice()) <= 0) {
            throw Errors.unprocessable("BID_OFFER_INVALID", rl.getId());
        }
        if (!rfq.isPartialQuantities() && line.getQuantity().compareTo(rl.getQuantity()) != 0) {
            throw Errors.unprocessable("PARTIAL_QTY_NOT_ALLOWED", rl.getId());
        }
        // I5 "the offer's multiple and MOQ are respected" (projected OfferUpserted.moq / orderMultiple of the
        // effective offer — the substitute's when there is one; an unknown value is not checked)
        if (offer != null && (offer.belowMoq(line.getQuantity()) || offer.offMultiple(line.getQuantity()))) {
            String qty = line.getQuantity().stripTrailingZeros().toPlainString();
            int moq = Objects.requireNonNullElse(offer.moq(), 1);
            int multiple = Objects.requireNonNullElse(offer.orderMultiple(), 1);
            throw Errors.unprocessable("OFFER_QTY_RULE", line.getName() + ": " + qty + " (MOQ " + moq + ", multiple "
                    + multiple + ")");
        }
        return line;
    }

    @Transactional
    public void withdraw(UUID seller, UUID bidId) {
        Bid bid = store.findBid(bidId).filter(b -> b.getSellerCompanyId().equals(seller))
                .orElseThrow(() -> Errors.notFound("Bid"));
        Rfq rfq = store.findRfqForUpdate(bid.getRfqId()).orElseThrow(() -> Errors.notFound("RFQ"));
        Instant now = clock.instant();
        if (!Rfq.PUBLISHED.equals(rfq.getStatus()) || !rfq.getDeadline().isAfter(now)) {
            throw Errors.conflict("RFQ_NOT_OPEN", "Deadline passed");
        }
        if (!Bid.SUBMITTED.equals(bid.getStatus()) && !Bid.DRAFT.equals(bid.getStatus())) {
            throw Errors.conflict("BID_NOT_EDITABLE", "Bid in status " + bid.getStatus() + " cannot be withdrawn");
        }
        boolean wasSubmitted = Bid.SUBMITTED.equals(bid.getStatus());
        bid.setStatus(Bid.WITHDRAWN);
        bid.setUpdatedAt(now);
        store.saveBid(bid);
        if (wasSubmitted) {
            events.bidWithdrawn(rfq, bid);
        }
    }

    // ================================================================== counter-offers

    @Transactional(readOnly = true)
    public List<Dto.CounterOffer> myCounters(UUID seller) {
        Instant now = clock.instant();
        List<Counter> counters = store.countersOfSeller(seller);
        Map<UUID, Rfq> rfqs = store.rfqsByIds(counters.stream().map(Counter::getRfqId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(Rfq::getId, Function.identity()));
        Map<UUID, Company> buyers = directory.companies(rfqs.values().stream().map(Rfq::getBuyerCompanyId)
                .collect(Collectors.toSet()));
        return counters.stream().filter(c -> rfqs.containsKey(c.getRfqId()))
                .sorted(Comparator.comparing((Counter c) -> !c.openAt(now)).thenComparing(Counter::getDueAt))
                .map(c -> {
                    Rfq rfq = rfqs.get(c.getRfqId());
                    return views.counterOffer(c, rfq, buyers.getOrDefault(rfq.getBuyerCompanyId(),
                            Company.unknown(rfq.getBuyerCompanyId())), now);
                }).toList();
    }

    @Transactional(readOnly = true)
    public Dto.CounterOfferView counter(UUID seller, UUID counterId) {
        Counter c = store.findCounter(counterId).filter(x -> x.getSellerCompanyId().equals(seller))
                .orElseThrow(() -> Errors.notFound("Counter-offer"));
        Rfq rfq = store.findRfq(c.getRfqId()).orElseThrow(() -> Errors.notFound("RFQ"));
        return views.counterOfferView(c, rfq, directory.companyOrUnknown(rfq.getBuyerCompanyId()), clock.instant());
    }

    /** SCR-221: ACCEPT (buyer price), NEW_PRICE (within [buyer, mine]) or REJECT per line → new bid revision. */
    @Transactional
    public void answerCounter(UUID seller, UUID counterId, Dto.AnswerCounterPayload payload) {
        Counter peek = store.findCounter(counterId).filter(x -> x.getSellerCompanyId().equals(seller))
                .orElseThrow(() -> Errors.notFound("Counter-offer"));
        Rfq rfq = store.findRfqForUpdate(peek.getRfqId()).orElseThrow(() -> Errors.notFound("RFQ"));
        Counter c = store.findCounterForUpdate(counterId).orElseThrow();
        Instant now = clock.instant();
        if (!c.openAt(now)) {
            throw Errors.conflict("COUNTER_EXPIRED", "Counter-offer expired");
        }
        List<Dto.CounterLineAnswer> answers = Objects.requireNonNullElse(payload.answers(), List.of());
        Bid bid = store.findBid(c.getBidId()).orElseThrow(() -> Errors.notFound("Bid"));
        List<Counter.Answer> stored = new ArrayList<>();
        Set<String> decisions = new HashSet<>();
        for (Counter.Line line : c.getLines()) {
            Dto.CounterLineAnswer a = answers.stream().filter(x -> line.rfqLineId().equals(x.rfqLineId())).findFirst()
                    .orElse(null);
            String decision = a == null || a.answer() == null ? "ACCEPT" : a.answer();
            String price = switch (decision) {
                case "ACCEPT" -> line.buyerPrice();
                case "REJECT" -> line.myPrice();
                case "NEW_PRICE" -> Cents.normalize(a.newPrice());
                default -> throw Errors.unprocessable("VALIDATION_ERROR", "Unknown answer " + decision);
            };
            if ("NEW_PRICE".equals(decision) && (price == null || Cents.of(price) < Cents.of(line.buyerPrice())
                    || Cents.of(price) > Cents.of(line.myPrice()))) {
                throw Errors.unprocessable("COUNTER_ANSWER_OUT_OF_RANGE", line.rfqLineId());
            }
            double margin = marginPct(price, line.unitCost());
            if (!"REJECT".equals(decision) && margin < MIN_MARGIN_PCT) {
                throw Errors.unprocessable("MARGIN_BELOW_MIN", String.valueOf(margin));
            }
            decisions.add(decision);
            stored.add(new Counter.Answer(line.rfqLineId(), decision, "NEW_PRICE".equals(decision) ? price : null));
            Bid.Line bl = bid.line(line.rfqLineId());
            if (bl != null) {
                if (bl.getSubstitute() != null) {
                    Bid.Substitute s = bl.getSubstitute();
                    bl.setSubstitute(new Bid.Substitute(s.offerId(), s.name(), s.sku(), s.reason(), price));
                } else {
                    bl.setUnitPrice(price);
                }
            }
        }
        c.setStatus(Counter.ANSWERED);
        c.setAnswers(stored);
        c.setAnswerComment(Objects.requireNonNullElse(payload.comment(), ""));
        c.setAnsweredAt(now);
        store.saveCounter(c);
        bid.setRevision(bid.getRevision() + 1);
        bid.setStatus(rfq.getShortlist().contains(seller.toString()) ? Bid.SHORTLISTED : Bid.SUBMITTED);
        bid.setCounterId(null);
        bid.setUpdatedAt(now);
        store.saveBid(bid);
        store.saveBidRevision(bid);
        if (Rfq.NEGOTIATING.equals(rfq.getStatus())) {
            rfq.setStatus(Rfq.CLOSED);
        }
        rfq.setUpdatedAt(now);
        store.updateRfq(rfq);
        String decision = decisions.equals(Set.of("ACCEPT")) ? "ACCEPTED"
                : decisions.equals(Set.of("REJECT")) ? "REJECTED" : "REVISED";
        events.counterAnswered(rfq, c, decision, bid.getRevision());
    }

    static double marginPct(String price, String cost) {
        long p = Cents.of(price);
        if (p == 0 || cost == null) {
            return 0;
        }
        double c = Double.parseDouble(cost);
        return Math.round(((p / 100.0 - c) / (p / 100.0)) * 1000) / 10.0;
    }
}
