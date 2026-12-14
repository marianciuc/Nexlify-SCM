package com.marianciuc.nexifly.rfq.service;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.rfq.domain.Award;
import com.marianciuc.nexifly.rfq.domain.Bid;
import com.marianciuc.nexifly.rfq.domain.BidMath;
import com.marianciuc.nexifly.rfq.domain.Cents;
import com.marianciuc.nexifly.rfq.domain.Counter;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Buyer side of tenders: SCR-113…121 (wizard, publication, Q&A, comparison, counter-offer, award). */
@Service
public class BuyerRfqService {

    static final Duration MIN_DEADLINE = Duration.ofHours(24);
    static final Duration DEFAULT_DELIVERY = Duration.ofDays(11);
    static final Duration REQUOTE_VALIDITY = Duration.ofMinutes(30);
    static final int DEFAULT_COUNTER_HOURS = 48;
    static final Set<String> SCOPES = Set.of("CATEGORIES", "INVITED", "PUBLIC");
    private static final DateTimeFormatter PREFIX = DateTimeFormatter.ofPattern("'ZO/'yyyy'/'MM'/'");

    private final RfqStore store;
    private final DirectoryStore directory;
    private final RfqViews views;
    private final RfqEvents events;
    private final Clock clock;
    private final JsonMapper mapper;
    private final BuyerLocations locations;
    private final DeliveryQuotes deliveryQuotes;

    @Autowired
    public BuyerRfqService(RfqStore store, DirectoryStore directory, RfqViews views, RfqEvents events, Clock clock,
                           JsonMapper mapper, BuyerLocations locations, DeliveryQuotes deliveryQuotes) {
        this.store = store;
        this.directory = directory;
        this.views = views;
        this.events = events;
        this.clock = clock;
        this.mapper = mapper;
        this.locations = locations;
        this.deliveryQuotes = deliveryQuotes;
    }

    /** Estimator-only re-quotes (unit tests). */
    public BuyerRfqService(RfqStore store, DirectoryStore directory, RfqViews views, RfqEvents events, Clock clock,
                           JsonMapper mapper, BuyerLocations locations) {
        this(store, directory, views, events, clock, mapper, locations, DeliveryQuotes.estimatorOnly());
    }

    /** Legacy placeholder stored by older drafts instead of a real users location id. */
    static final String LEGACY_LOCATION = "loc-main";

    /**
     * The buyer's real default delivery location: users {@code /companies/{id}/locations} (kind DEFAULT), else the
     * location projected for the company; none → 422 {@code RFQ_DELIVERY_LOCATION_MISSING}.
     */
    String defaultLocation(UUID buyer) {
        Optional<String> fromUsers = locations.defaultLocationId(buyer);
        if (fromUsers.isPresent()) {
            return fromUsers.get();
        }
        String projected = directory.companyOrUnknown(buyer).locationId();
        if (projected != null && !projected.isBlank() && !LEGACY_LOCATION.equals(projected)) {
            return projected;
        }
        throw Errors.unprocessable("RFQ_DELIVERY_LOCATION_MISSING",
                "The buyer company has no delivery location; add one in the company settings");
    }

    static boolean missingLocation(String locationId) {
        return locationId == null || locationId.isBlank() || LEGACY_LOCATION.equals(locationId);
    }

    // ================================================================== reads

    @Transactional(readOnly = true)
    public List<Dto.BuyerRfq> list(UUID buyer) {
        Instant now = clock.instant();
        return store.rfqsOfBuyer(buyer).stream().map(r -> views.buyerView(r, now)).toList();
    }

    @Transactional(readOnly = true)
    public Dto.BuyerRfqSummary summary(UUID buyer) {
        Instant since = clock.instant().minus(Duration.ofDays(30));
        List<Rfq> rfqs = store.rfqsOfBuyer(buyer).stream().filter(r -> !Rfq.DRAFT.equals(r.getStatus())).toList();
        List<Bid> bids = store.bidsOfRfqs(rfqs.stream().map(Rfq::getId).toList()).stream()
                .filter(b -> !Bid.DRAFT.equals(b.getStatus())).toList();
        int offers30d = (int) bids.stream().filter(b -> b.getSubmittedAt() != null && b.getSubmittedAt().isAfter(since))
                .count();
        double avg = rfqs.isEmpty() ? 0 : Math.round(bids.size() * 10.0 / rfqs.size()) / 10.0;
        return new Dto.BuyerRfqSummary(offers30d, avg, savingsVsTarget(rfqs));
    }

    /** Awarded value vs target of the awarded quantities, percent points (negative = savings). */
    double savingsVsTarget(List<Rfq> rfqs) {
        long awarded = 0;
        long target = 0;
        for (Rfq r : rfqs) {
            if (r.getAward() == null) {
                continue;
            }
            for (Award a : store.awardsOfRfq(r.getId())) {
                if (Award.FAILED.equals(a.getStatus())) {
                    continue;
                }
                for (Award.Line l : a.getLines()) {
                    long t = Cents.of(l.targetPrice());
                    if (t > 0) {
                        awarded += Cents.of(l.lineNet());
                        target += Cents.times(t, l.quantity());
                    }
                }
            }
        }
        return target == 0 ? 0 : Math.round((awarded - target) * 1000.0 / target) / 10.0;
    }

    @Transactional(readOnly = true)
    public List<Dto.RfqSellerCandidate> sellerCandidates(UUID buyer) {
        List<Company> sellers = directory.sellers().stream().filter(c -> !c.id().equals(buyer)).toList();
        Map<UUID, List<Offer>> offers = directory.allActiveOffers().stream()
                .collect(Collectors.groupingBy(Offer::sellerCompanyId));
        return sellers.stream().map(c -> new Dto.RfqSellerCandidate(c.id().toString(), c.displayName(),
                Objects.requireNonNullElse(c.city(), ""), c.nip(), c.reliabilityOrNew(),
                views.sellerCategoryLabels(c),
                offers.getOrDefault(c.id(), List.of()).stream().map(o -> o.masterProductId())
                        .filter(Objects::nonNull).map(UUID::toString).distinct().toList(),
                c.quotesDescriptive())).toList();
    }

    @Transactional(readOnly = true)
    public Dto.BuyerRfq get(Rfq rfq) {
        return views.buyerView(rfq, clock.instant());
    }

    @Transactional(readOnly = true)
    public List<Dto.PurchaseOrder> awardOrders(UUID buyer, UUID rfqId) {
        Rfq rfq = own(store.findRfq(rfqId), buyer);
        return views.purchaseOrders(rfq, store.awardsOfRfq(rfq.getId()));
    }

    // ================================================================== wizard

    @Transactional
    public Dto.BuyerRfq saveDraft(CurrentUser user, UUID id, Dto.SaveRfqDraftPayload payload) {
        UUID buyer = user.companyId();
        Instant now = clock.instant();
        Rfq rfq;
        boolean create = id == null;
        if (create) {
            rfq = new Rfq();
            rfq.setId(UUID.randomUUID());
            rfq.setNumber(store.nextNumber(PREFIX.format(now.atZone(RfqEvents.WARSAW))));
            rfq.setBuyerCompanyId(buyer);
            rfq.setCreatedBy(user.userId());
            rfq.setCreatedAt(now);
            rfq.setDeliveryBy(now.plus(DEFAULT_DELIVERY));
            rfq.setDeliveryLocationId(defaultLocation(buyer));
        } else {
            rfq = own(store.findRfqForUpdate(id), buyer);
            if (!Rfq.DRAFT.equals(rfq.getStatus())) {
                throw Errors.conflict("RFQ_NOT_DRAFT", "Only a draft can be edited");
            }
        }
        applyParams(rfq, payload.params());
        rfq.setLines(normalizeLines(payload.lines()));
        rfq.setInvitedSellerIds(payload.invitedSellerIds() == null ? new ArrayList<>()
                : payload.invitedSellerIds().stream().filter(s -> RfqViews.uuid(s) != null && !s.equals(buyer.toString()))
                .distinct().collect(Collectors.toCollection(ArrayList::new)));
        rfq.setCategory(rfq.getLines().isEmpty() ? "" : RfqViews.topCategory(rfq.getLines().getFirst().getCategory()));
        rfq.setReachCount(reach(rfq));
        rfq.setUpdatedAt(now);
        if (create) {
            store.insertRfq(rfq);
        } else {
            store.updateRfq(rfq);
        }
        return views.buyerView(rfq, now);
    }

    private static void applyParams(Rfq rfq, Dto.BuyerRfqParams params) {
        if (params == null) {
            return;
        }
        rfq.setTitle(Objects.requireNonNullElse(params.title(), "").trim());
        rfq.setDeadline(params.deadline());
        if (params.currency() != null && !params.currency().isBlank()) {
            rfq.setCurrency(params.currency().toUpperCase(Locale.ROOT));
        }
        if (params.scope() != null) {
            if (!SCOPES.contains(params.scope())) {
                throw Errors.unprocessable("RFQ_SCOPE_INVALID", "Unknown scope " + params.scope());
            }
            rfq.setScope(params.scope());
        }
        rfq.setTargetPriceVisible(Boolean.TRUE.equals(params.targetPriceVisible()));
        rfq.setPartialQuantities(!Boolean.FALSE.equals(params.partialQuantities()));
        rfq.setSubstitutesAllowed(!Boolean.FALSE.equals(params.substitutesAllowed()));
        rfq.setAwardPerLine(!Boolean.FALSE.equals(params.awardPerLine()));
        rfq.setEarlyAward(Boolean.TRUE.equals(params.earlyAward()));
        if (!rfq.isAwardPerLine()) {
            rfq.setMode("Total");
        }
    }

    /** Server-side line data: ids, quantities, catalog product facts and the market hint (never trusted from UI). */
    private List<Rfq.RfqLine> normalizeLines(List<Rfq.RfqLine> input) {
        if (input == null) {
            return new ArrayList<>();
        }
        Set<UUID> productIds = input.stream().map(l -> RfqViews.uuid(l.getMasterProductId()))
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, Product> products = directory.products(productIds);
        Map<UUID, List<Offer>> offers = directory.offersOfProducts(productIds).stream()
                .filter(Offer::active).collect(Collectors.groupingBy(Offer::masterProductId));
        List<Rfq.RfqLine> lines = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (Rfq.RfqLine l : input) {
            if (l.getId() == null || l.getId().isBlank() || !ids.add(l.getId())) {
                l.setId(UUID.randomUUID().toString());
                ids.add(l.getId());
            }
            if (l.getQuantity() == null || l.getQuantity().signum() < 0) {
                throw Errors.unprocessable("RFQ_LINE_INVALID", "Quantity must be positive: " + l.getName());
            }
            l.setQuantity(RfqViews.qty(l.getQuantity()));
            l.setSource("DESCRIPTIVE".equals(l.getSource()) ? "DESCRIPTIVE" : "CATALOG");
            l.setTargetPrice(Cents.normalize(l.getTargetPrice()));
            l.setName(Objects.requireNonNullElse(l.getName(), "").trim());
            l.setSpecification(Objects.requireNonNullElse(l.getSpecification(), ""));
            l.setCategory(Objects.requireNonNullElse(l.getCategory(), ""));
            l.setUnit(l.getUnit() == null || l.getUnit().isBlank() ? "szt." : l.getUnit());
            l.setAwardStatus(Rfq.LINE_OPEN); // server-owned: set by the award only
            l.setAwardedQuantity(BigDecimal.ZERO);
            UUID productId = RfqViews.uuid(l.getMasterProductId());
            if (l.descriptive()) {
                l.setMasterProductId(null);
                l.setGtin(null);
                l.setMarket(null);
            } else if (productId != null) {
                Product p = products.get(productId);
                if (p != null) {
                    if (l.getName().isBlank()) {
                        l.setName(p.name());
                    }
                    l.setGtin(p.gtin());
                    if (l.getCategory().isBlank() && p.category() != null) {
                        l.setCategory(p.category());
                    }
                }
                List<Offer> market = offers.getOrDefault(productId, List.of());
                String best = market.stream().map(Offer::netPrice).filter(Objects::nonNull).min(BigDecimal::compareTo)
                        .map(v -> v.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()).orElse(null);
                l.setMarket(new Rfq.Market(market.size(), best));
            }
            lines.add(l);
        }
        return lines;
    }

    /** Sellers notified on publication ("14 sprzedawców z kategorii"). */
    int reach(Rfq rfq) {
        Set<String> invited = new HashSet<>(rfq.getInvitedSellerIds());
        if ("INVITED".equals(rfq.getScope())) {
            return invited.size();
        }
        List<Company> sellers = directory.sellers().stream().filter(c -> !c.id().equals(rfq.getBuyerCompanyId()))
                .toList();
        if ("PUBLIC".equals(rfq.getScope())) {
            return sellers.size();
        }
        categoryMatches(rfq, sellers).forEach(id -> invited.add(id.toString()));
        return invited.size();
    }

    /**
     * {@code CATEGORIES} tenders: the sellers matched by category (same rule as {@link #reach}) that are not on the
     * invitation list — sent as {@code RfqPublished.matchedSellerIds[]} so notification can invite them. Empty for the
     * other scopes.
     */
    List<UUID> matchedSellers(Rfq rfq) {
        if (!"CATEGORIES".equals(rfq.getScope())) {
            return List.of();
        }
        Set<String> invited = new HashSet<>(rfq.getInvitedSellerIds());
        List<Company> sellers = directory.sellers().stream().filter(c -> !c.id().equals(rfq.getBuyerCompanyId()))
                .toList();
        return categoryMatches(rfq, sellers).stream().filter(id -> !invited.contains(id.toString())).toList();
    }

    private List<UUID> categoryMatches(Rfq rfq, List<Company> sellers) {
        Set<String> cats = RfqViews.rfqCategories(rfq);
        return sellers.stream().filter(c -> views.sellerCategories(c).stream().anyMatch(cats::contains))
                .map(Company::id).distinct().toList();
    }

    @Transactional
    public Dto.BuyerRfq publish(CurrentUser user, UUID id) {
        Rfq rfq = own(store.findRfqForUpdate(id), user.companyId());
        Instant now = clock.instant();
        if (!Rfq.DRAFT.equals(rfq.getStatus())) {
            throw Errors.conflict("RFQ_NOT_DRAFT", "Only a draft can be published");
        }
        Company company = directory.company(user.companyId()).orElse(null);
        if (!user.hasCapability("BUY") || (company != null && (!company.verified() || company.blocked()))) {
            throw Errors.forbidden("COMPANY_NOT_VERIFIED", "Only a verified buying company can publish tenders");
        }
        if (rfq.getTitle().isBlank() || rfq.getLines().isEmpty()
                || rfq.getLines().stream().anyMatch(l -> l.getQuantity().signum() <= 0 || l.getName().isBlank())) {
            throw Errors.unprocessable("RFQ_INCOMPLETE", "Title and at least one line with a quantity are required");
        }
        if (rfq.getDeadline() == null || rfq.getDeadline().isBefore(now.plus(MIN_DEADLINE))) {
            throw Errors.unprocessable("RFQ_DEADLINE_TOO_SOON", "The deadline must be at least 24 h from now");
        }
        if ("INVITED".equals(rfq.getScope()) && rfq.getInvitedSellerIds().isEmpty()) {
            throw Errors.unprocessable("RFQ_NO_INVITATIONS", "Invite at least one seller");
        }
        if (rfq.getDeliveryBy() == null || rfq.getDeliveryBy().isBefore(rfq.getDeadline())) {
            rfq.setDeliveryBy(rfq.getDeadline().plus(Duration.ofDays(7)));
        }
        rfq.setStatus(Rfq.PUBLISHED);
        rfq.setPublishedAt(now);
        rfq.setReachCount(reach(rfq));
        rfq.setUpdatedAt(now);
        store.updateRfq(rfq);
        events.published(rfq, matchedSellers(rfq));
        return views.buyerView(rfq, now);
    }

    @Transactional
    public Dto.BuyerRfq cancel(UUID buyer, UUID id, Dto.CancelRfqPayload payload) {
        Rfq rfq = own(store.findRfqForUpdate(id), buyer);
        Instant now = clock.instant();
        if (!rfq.inActiveState() && !Rfq.DRAFT.equals(rfq.getStatus())) {
            throw Errors.conflict("RFQ_INVALID_TRANSITION", "Tender in status " + rfq.getStatus() + " cannot be cancelled");
        }
        String reason = payload == null || payload.reason() == null ? "OTHER" : payload.reason();
        String message = payload == null || payload.message() == null ? "" : payload.message().trim();
        rfq.setStatus(Rfq.CANCELLED);
        rfq.setCancel(new Rfq.Cancel(reason, message, now));
        rfq.setUpdatedAt(now);
        List<UUID> notified = new ArrayList<>();
        for (Bid b : store.bidsOfRfq(rfq.getId())) {
            if (!Bid.WITHDRAWN.equals(b.getStatus()) && !Bid.DRAFT.equals(b.getStatus())) {
                b.setStatus(Bid.REJECTED);
                b.setCounterId(null);
                b.setUpdatedAt(now);
                store.saveBid(b);
                notified.add(b.getSellerCompanyId());
            }
        }
        expireCounter(rfq, now);
        store.updateRfq(rfq);
        events.cancelled(rfq, notified);
        return views.buyerView(rfq, now);
    }

    /**
     * Early close by the author (flow 43): PUBLISHED → CLOSED before the deadline. New bids and withdrawals are refused
     * from now on ({@code RFQ_NOT_OPEN}), the tender moves to evaluation / counter-offer / award like at the deadline,
     * and {@code RfqClosed{reason=BUYER}} tells the invited and bidding sellers that offers are no longer accepted.
     */
    @Transactional
    public Rfq closeEarly(UUID buyer, UUID id) {
        Rfq rfq = own(store.findRfqForUpdate(id), buyer);
        Instant now = clock.instant();
        if (!Rfq.PUBLISHED.equals(rfq.getStatus())) {
            throw Errors.conflict("RFQ_INVALID_TRANSITION", "Tender in status " + rfq.getStatus() + " cannot be closed");
        }
        rfq.setStatus(Rfq.CLOSED);
        rfq.setClosedAt(now);
        rfq.setUpdatedAt(now);
        store.updateRfq(rfq);
        List<UUID> bidders = store.bidsOfRfq(rfq.getId()).stream()
                .filter(b -> !Bid.WITHDRAWN.equals(b.getStatus()) && !Bid.DRAFT.equals(b.getStatus()))
                .map(Bid::getSellerCompanyId).distinct().toList();
        events.closed(rfq, "BUYER", bidders);
        return rfq;
    }

    @Transactional
    public Dto.BuyerRfq answerQuestion(UUID buyer, UUID id, String questionId, String answer) {
        Rfq rfq = own(store.findRfqForUpdate(id), buyer);
        if (answer == null || answer.isBlank()) {
            throw Errors.unprocessable("VALIDATION_ERROR", "Answer must not be empty");
        }
        Rfq.Question q = rfq.getQuestions().stream().filter(x -> x.getId().equals(questionId)).findFirst()
                .orElseThrow(() -> Errors.notFound("Question"));
        Instant now = clock.instant();
        q.setAnswer(answer.trim());
        q.setAnsweredAt(now);
        rfq.setUpdatedAt(now);
        store.updateRfq(rfq);
        return views.buyerView(rfq, now);
    }

    // ================================================================== evaluation & counter-offer

    @Transactional
    public Dto.BuyerRfq patchEvaluation(UUID buyer, UUID id, JsonNode patch) {
        Rfq rfq = own(store.findRfqForUpdate(id), buyer);
        Instant now = clock.instant();
        Rfq.Weights weights = has(patch, "weights") ? mapper.treeToValue(patch.get("weights"), Rfq.Weights.class) : null;
        String mode = has(patch, "mode") ? patch.get("mode").asString() : null;
        if (weights != null && !weights.valid()) {
            throw Errors.unprocessable("RFQ_WEIGHTS_SUM_INVALID", "Score weights must sum to 1.00");
        }
        if (mode != null && !mode.equals("Total") && !mode.equals("PerItem")) {
            throw Errors.unprocessable("VALIDATION_ERROR", "Unknown award mode " + mode);
        }
        if ("PerItem".equals(mode) && !rfq.isAwardPerLine()) {
            throw Errors.unprocessable("SPLIT_NOT_ALLOWED", "The tender does not allow a per-line award");
        }
        if (weights != null) {
            rfq.setWeights(weights);
        }
        if (has(patch, "shortlist")) {
            List<String> shortlist = new ArrayList<>();
            patch.get("shortlist").forEach(n -> shortlist.add(n.asString()));
            updateShortlist(rfq, shortlist, now);
        }
        boolean modeChanged = mode != null && !mode.equals(rfq.getMode());
        if (mode != null) {
            rfq.setMode(mode);
        }
        if (patch != null && patch.has("plan")) {
            JsonNode plan = patch.get("plan");
            rfq.setPlan(plan == null || plan.isNull() ? null
                    : new ArrayList<>(List.of(mapper.treeToValue(plan, Rfq.PlanLine[].class))));
            rfq.setDeliveryRequote(null);
        } else if (modeChanged) {
            // a new mode invalidates a hand-made plan and its delivery re-quote
            rfq.setPlan(null);
            rfq.setDeliveryRequote(null);
        }
        rfq.setUpdatedAt(now);
        store.updateRfq(rfq);
        return views.buyerView(rfq, now);
    }

    private void updateShortlist(Rfq rfq, List<String> shortlist, Instant now) {
        rfq.setShortlist(shortlist);
        if (!Rfq.CLOSED.equals(rfq.getStatus()) && !Rfq.NEGOTIATING.equals(rfq.getStatus())) {
            return;
        }
        for (Bid b : store.bidsOfRfq(rfq.getId())) {
            boolean listed = shortlist.contains(b.getSellerCompanyId().toString()) || shortlist.contains(b.getId().toString());
            String next = listed && Bid.SUBMITTED.equals(b.getStatus()) ? Bid.SHORTLISTED
                    : !listed && Bid.SHORTLISTED.equals(b.getStatus()) ? Bid.SUBMITTED : null;
            if (next != null) {
                b.setStatus(next);
                b.setUpdatedAt(now);
                store.saveBid(b);
            }
        }
    }

    @Transactional
    public Dto.BuyerRfq sendCounter(UUID buyer, UUID id, Dto.SendCounterPayload payload) {
        Rfq rfq = own(store.findRfqForUpdate(id), buyer);
        Instant now = clock.instant();
        if (rfq.isCounterRoundUsed() || rfq.getCounterId() != null) {
            throw Errors.conflict("COUNTER_ROUND_USED", "The single counter-offer round has been used");
        }
        if (!Rfq.CLOSED.equals(rfq.getStatus())) {
            throw Errors.conflict("RFQ_INVALID_TRANSITION", "A counter-offer is possible only after the deadline");
        }
        UUID sellerId = RfqViews.uuid(payload.sellerId());
        Bid bid = sellerId == null ? null : store.findBid(rfq.getId(), sellerId).orElse(null);
        Company seller = sellerId == null ? null : directory.companyOrUnknown(sellerId);
        if (bid == null || Bid.NOT_AWARDABLE.contains(bid.getStatus()) || bid.expiredAt(now) || seller.blocked()) {
            throw Errors.conflict("BID_EXPIRED", "The bid can no longer be negotiated");
        }
        Map<UUID, Offer> offers = directory.offers(bid.getLines().stream()
                .map(l -> RfqViews.uuid(l.effectiveOfferId())).filter(Objects::nonNull).toList());
        List<Counter.Line> lines = new ArrayList<>();
        for (Dto.CounterLinePrice entry : Objects.requireNonNullElse(payload.lines(), List.<Dto.CounterLinePrice>of())) {
            Bid.Line bl = bid.line(entry.rfqLineId());
            Rfq.RfqLine rl = rfq.line(entry.rfqLineId());
            if (bl == null || rl == null || !bl.offered()) {
                continue;
            }
            long price = Cents.of(entry.price());
            if (price <= 0 || price >= Cents.of(bl.effectivePrice())) {
                throw Errors.unprocessable("COUNTER_PRICE_INVALID", entry.rfqLineId());
            }
            lines.add(new Counter.Line(rl.getId(), rl.getName(), bl.effectivePrice(), Cents.str(price),
                    bl.getQuantity(), unitCost(bl, offers)));
        }
        if (lines.isEmpty()) {
            throw Errors.unprocessable("COUNTER_EMPTY", "Choose at least one line");
        }
        int hours = payload.hours() == null ? DEFAULT_COUNTER_HOURS : Math.max(1, Math.min(168, payload.hours()));
        Counter c = new Counter();
        c.setId(UUID.randomUUID());
        c.setRfqId(rfq.getId());
        c.setBidId(bid.getId());
        c.setSellerCompanyId(sellerId);
        c.setCreatedAt(now);
        c.setDueAt(now.plus(Duration.ofHours(hours)));
        c.setLines(lines);
        c.setComment(Objects.requireNonNullElse(payload.comment(), ""));
        Set<String> touched = lines.stream().map(Counter.Line::rfqLineId).collect(Collectors.toSet());
        long revenue = 0;
        long cost = 0;
        for (Bid.Line bl : bid.offeredLines()) {
            if (!touched.contains(bl.getRfqLineId())) {
                revenue += Cents.times(Cents.of(bl.effectivePrice()), bl.getQuantity());
                cost += Cents.times(Cents.of(unitCost(bl, offers)), bl.getQuantity());
            }
        }
        c.setOtherRevenue(Cents.str(revenue));
        c.setOtherCost(Cents.str(cost));
        store.saveCounter(c);
        bid.setStatus(Bid.COUNTERED);
        bid.setCounterId(c.getId());
        bid.setUpdatedAt(now);
        store.saveBid(bid);
        rfq.setStatus(Rfq.NEGOTIATING);
        rfq.setCounterRoundUsed(true);
        rfq.setCounterId(c.getId());
        rfq.setUpdatedAt(now);
        store.updateRfq(rfq);
        events.counterSent(rfq, c);
        return views.buyerView(rfq, now);
    }

    /** Seller's unit cost of a bid line (offer projection), else 85 % of the price as a neutral estimate. */
    static String unitCost(Bid.Line line, Map<UUID, Offer> offers) {
        Offer offer = byId(offers, line.effectiveOfferId());
        if (offer != null && offer.unitCost() != null) {
            return offer.unitCost().setScale(3, java.math.RoundingMode.HALF_UP).toPlainString();
        }
        return new BigDecimal(Cents.str(Cents.of(line.effectivePrice()))).multiply(new BigDecimal("0.85"))
                .setScale(3, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    private void expireCounter(Rfq rfq, Instant now) {
        if (rfq.getCounterId() == null) {
            return;
        }
        store.findCounter(rfq.getCounterId()).filter(c -> Counter.OPEN.equals(c.getStatus())).ifPresent(c -> {
            c.setStatus(Counter.EXPIRED);
            store.saveCounter(c);
        });
    }

    // ================================================================== award

    /** DLG-116: delivery quoted in the bids vs a fresh quote for each future order of the plan. */
    @Transactional(readOnly = true)
    public List<Dto.DeliveryRequoteRow> requote(UUID buyer, UUID id, List<Rfq.PlanLine> plan) {
        Rfq rfq = own(store.findRfq(id), buyer);
        Instant now = clock.instant();
        List<Bid> bids = store.bidsOfRfq(rfq.getId());
        Map<UUID, Company> sellers = views.sellersOf(bids);
        List<BidMath.Quote> quotes = views.quotes(bids, sellers, now);
        Company buyerCompany = directory.companyOrUnknown(buyer);
        List<Dto.DeliveryRequoteRow> rows = new ArrayList<>();
        for (BidMath.PlanOrder order : BidMath.planOrders(RfqViews.lineRefs(rfq), quotes,
                Objects.requireNonNullElse(plan, List.of()), Map.of())) {
            Company seller = sellers.getOrDefault(UUID.fromString(order.sellerId()),
                    Company.unknown(UUID.fromString(order.sellerId())));
            // note 23 §4.3 step 3: logistic re-quote of only the awarded lines (estimator when unavailable)
            Bid bid = bids.stream().filter(b -> order.sellerId().equals(b.getSellerCompanyId().toString()))
                    .findFirst().orElse(null);
            Map<String, String> offerByLine = new HashMap<>();
            if (bid != null) {
                bid.offeredLines().forEach(l -> offerByLine.put(l.getRfqLineId(), l.effectiveOfferId()));
            }
            Bid.Delivery fresh = deliveryQuotes.quote(new DeliveryQuotes.Request(seller, buyerCompany,
                    bid == null ? "" : bid.getWarehouseId(), rfq.getDeliveryLocationId(),
                    order.lines().stream().map(l -> new DeliveryQuotes.Line(l.rfqLineId(),
                            offerByLine.get(l.rfqLineId()), l.quantity(), l.value())).toList()));
            rows.add(new Dto.DeliveryRequoteRow(order.sellerId(), seller.displayName(), order.lines().size(),
                    Cents.str(order.delivery()), fresh.total()));
        }
        return rows;
    }

    static String deliveryCity(Company buyer) {
        return buyer.locationCity() != null ? buyer.locationCity() : buyer.city();
    }

    @Transactional
    public Dto.BuyerRfq acceptRequote(UUID buyer, UUID id, List<Dto.DeliveryRequoteRow> rows) {
        Rfq rfq = own(store.findRfqForUpdate(id), buyer);
        Instant now = clock.instant();
        Map<String, String> prices = new LinkedHashMap<>();
        for (Dto.DeliveryRequoteRow row : Objects.requireNonNullElse(rows, List.<Dto.DeliveryRequoteRow>of())) {
            String price = Cents.normalize(row.current());
            if (row.sellerId() != null && price != null) {
                prices.put(row.sellerId(), price);
            }
        }
        rfq.setDeliveryRequote(new Rfq.Requote(now, prices));
        rfq.setUpdatedAt(now);
        store.updateRfq(rfq);
        return views.buyerView(rfq, now);
    }

    /**
     * DLG-117: line-level award (note 23 §4.3, §6, I11). One {@link Award} per seller, each published as
     * {@code RfqAwarded} v2 through the outbox; the orders service creates the orders (flow 43).
     */
    @Transactional
    public Dto.AwardRfqResult award(CurrentUser user, UUID id, Dto.AwardRfqPayload payload) {
        UUID buyer = user.companyId();
        Rfq rfq = own(store.findRfqForUpdate(id), buyer);
        Instant now = clock.instant();
        List<Bid> bids = store.bidsOfRfq(rfq.getId());
        Map<UUID, Company> sellers = views.sellersOf(bids);
        List<BidMath.Quote> quotes = views.quotes(bids, sellers, now);
        List<BidMath.LineRef> refs = RfqViews.lineRefs(rfq);

        boolean reAward = Rfq.AWARDED.equals(rfq.getStatus()) && rfq.getAward() != null
                && !rfq.getAward().getFailedLineIds().isEmpty();
        boolean early = Rfq.PUBLISHED.equals(rfq.getStatus()) && rfq.isEarlyAward()
                && refs.stream().allMatch(l -> quotes.stream().anyMatch(q -> q.line(l.id()) != null));
        if (!reAward && !early && !Rfq.CLOSED.equals(rfq.getStatus()) && !Rfq.NEGOTIATING.equals(rfq.getStatus())) {
            throw Errors.conflict("RFQ_INVALID_TRANSITION", "Tender in status " + rfq.getStatus() + " cannot be awarded");
        }
        List<Rfq.PlanLine> plan = Objects.requireNonNullElse(payload.plan(), List.<Rfq.PlanLine>of()).stream()
                .filter(p -> p.quantity() != null && p.quantity().signum() > 0).toList();
        if (plan.isEmpty()) {
            throw Errors.unprocessable("AWARD_EMPTY", "The award plan is empty");
        }
        Map<UUID, Offer> offers = directory.offers(bids.stream().flatMap(b -> b.getLines().stream())
                .map(l -> RfqViews.uuid(l.effectiveOfferId())).filter(Objects::nonNull).collect(Collectors.toSet()));
        validatePlan(rfq, plan, bids, sellers, offers, now, reAward);
        String mode = "PerItem".equals(payload.mode()) ? "PerItem" : "Total";

        Map<String, Long> override = new HashMap<>();
        if (rfq.getDeliveryRequote() != null && rfq.getDeliveryRequote().at().plus(REQUOTE_VALIDITY).isAfter(now)) {
            rfq.getDeliveryRequote().prices().forEach((seller, price) -> override.put(seller, Cents.of(price)));
        }
        List<BidMath.PlanOrder> orders = BidMath.planOrders(refs, quotes, plan, override);
        if (missingLocation(rfq.getDeliveryLocationId())) {
            // tenders drafted before the location fix carry the "loc-main" placeholder: orders needs a real id
            rfq.setDeliveryLocationId(defaultLocation(buyer));
        }
        Company buyerCompany = directory.companyOrUnknown(buyer);
        Set<UUID> productIds = plan.stream().map(p -> RfqViews.uuid(p.mappedProductId()))
                .filter(Objects::nonNull).collect(Collectors.toCollection(HashSet::new));
        offers.values().stream().map(Offer::masterProductId).filter(Objects::nonNull).forEach(productIds::add);
        Map<UUID, Product> products = directory.products(productIds);
        ZonedDateTime day = Objects.requireNonNullElse(rfq.getDeliveryBy(), now.plus(Duration.ofDays(7)))
                .atZone(RfqEvents.WARSAW);
        List<Award> created = new ArrayList<>();
        long net = 0;
        for (BidMath.PlanOrder order : orders) {
            UUID sellerId = UUID.fromString(order.sellerId());
            Bid bid = bids.stream().filter(b -> b.getSellerCompanyId().equals(sellerId)).findFirst().orElseThrow();
            Company seller = sellers.getOrDefault(sellerId, Company.unknown(sellerId));
            Award a = new Award();
            a.setId(UUID.randomUUID());
            a.setRfqId(rfq.getId());
            a.setBidId(bid.getId());
            a.setSellerCompanyId(sellerId);
            a.setBuyerCompanyId(buyer);
            a.setAwardedBy(user.userId());
            a.setCreatedAt(now);
            a.setGoodsNet(Cents.str(order.goods()));
            a.setDeliveryNet(Cents.str(order.delivery()));
            a.setRiskReview(seller.reliabilityOrNew() < 40);
            a.setWindowStart(day.with(LocalTime.of(8, 0)).toInstant());
            a.setWindowEnd(day.with(LocalTime.of(12, 0)).toInstant());
            a.getHistory().add(new Award.History("SUBMITTED", now, Objects.requireNonNullElse(buyerCompany.name(), "")));
            for (BidMath.PlanOrderLine pl : order.lines()) {
                a.getLines().add(awardLine(rfq.line(pl.rfqLineId()), bid.line(pl.rfqLineId()), pl, offers, products));
            }
            store.saveAward(a);
            created.add(a);
            net += order.net();
        }

        // bid statuses (I11): every awarded line won → ACCEPTED, some → PARTIALLY_ACCEPTED, none → REJECTED
        Map<UUID, Set<String>> won = new HashMap<>();
        for (Award a : store.awardsOfRfq(rfq.getId())) {
            if (!Award.FAILED.equals(a.getStatus())) {
                a.getLines().forEach(l -> won.computeIfAbsent(a.getSellerCompanyId(), k -> new HashSet<>()).add(l.rfqLineId()));
            }
        }
        // sellers who bid but won nothing (told once: a re-award skips the bids already rejected / expired before)
        Set<UUID> notAwarded = new LinkedHashSet<>();
        for (Bid b : bids) {
            if (Bid.WITHDRAWN.equals(b.getStatus()) || Bid.DRAFT.equals(b.getStatus())) {
                continue;
            }
            Set<String> lines = won.getOrDefault(b.getSellerCompanyId(), Set.of());
            boolean alreadyLost = Bid.REJECTED.equals(b.getStatus()) || Bid.EXPIRED.equals(b.getStatus());
            if (lines.isEmpty() && !(reAward && alreadyLost)) {
                notAwarded.add(b.getSellerCompanyId());
            }
            String status = lines.isEmpty() ? (Bid.EXPIRED.equals(b.getStatus()) ? Bid.EXPIRED : Bid.REJECTED)
                    : lines.size() >= b.offeredLines().size() ? Bid.ACCEPTED : Bid.PARTIALLY_ACCEPTED;
            b.setStatus(status);
            b.setCounterId(null);
            b.setUpdatedAt(now);
            store.saveBid(b);
        }
        // RfqAwarded v2 per award; the losers ride on the last award of this decision only (one notification each)
        for (int i = 0; i < created.size(); i++) {
            events.awarded(rfq, created.get(i), mode,
                    i == created.size() - 1 ? List.copyOf(notAwarded) : List.of());
        }

        Rfq.AwardResult previous = rfq.getAward();
        Rfq.AwardResult result = new Rfq.AwardResult();
        BidMath.WholeOption whole = BidMath.bestWhole(refs, quotes);
        result.setAt(now);
        result.setMode(mode);
        if (reAward) {
            result.getAwardIds().addAll(previous.getAwardIds());
            Set<String> reawarded = plan.stream().map(Rfq.PlanLine::rfqLineId).collect(Collectors.toSet());
            result.getFailedLineIds().addAll(previous.getFailedLineIds().stream().filter(l -> !reawarded.contains(l)).toList());
        }
        created.forEach(a -> result.getAwardIds().add(a.getId().toString()));
        result.setTotalNet(Cents.str(net + (reAward ? Cents.of(previous.getTotalNet()) : 0)));
        result.setBestWholeNet(reAward ? previous.getBestWholeNet() : whole == null ? null : Cents.str(whole.total()));
        result.setBestWholeSeller(reAward ? previous.getBestWholeSeller() : whole == null ? null
                : sellers.getOrDefault(UUID.fromString(whole.sellerId()), Company.unknown(UUID.fromString(whole.sellerId())))
                .displayName());
        result.setTargetNet(Cents.str(BidMath.targetTotal(refs)));
        rfq.setAward(result);
        rfq.refreshLineAwards(store.awardsOfRfq(rfq.getId()));
        rfq.setStatus(Rfq.AWARDED);
        rfq.setMode(mode);
        rfq.setPlan(null);
        rfq.setDeliveryRequote(null);
        expireCounter(rfq, now);
        rfq.setUpdatedAt(now);
        store.updateRfq(rfq);
        return new Dto.AwardRfqResult(views.buyerView(rfq, now), views.purchaseOrders(rfq, created));
    }

    private void validatePlan(Rfq rfq, List<Rfq.PlanLine> plan, List<Bid> bids, Map<UUID, Company> sellers,
                              Map<UUID, Offer> offers, Instant now, boolean reAward) {
        Set<String> sellerIds = plan.stream().map(Rfq.PlanLine::sellerId).collect(Collectors.toCollection(java.util.LinkedHashSet::new));
        if (sellerIds.size() > 1 && !rfq.isAwardPerLine()) {
            throw Errors.unprocessable("SPLIT_NOT_ALLOWED", "The tender is awarded as a whole to one seller");
        }
        for (String sellerId : sellerIds) {
            UUID seller = RfqViews.uuid(sellerId);
            Bid bid = bids.stream().filter(b -> b.getSellerCompanyId().equals(seller)).findFirst().orElse(null);
            Company company = seller == null ? null : sellers.get(seller);
            if (company != null && company.blocked()) {
                throw Errors.unprocessable("SELLER_BLOCKED", company.displayName());
            }
            if (bid == null || Bid.NOT_AWARDABLE.contains(bid.getStatus()) || bid.expiredAt(now)) {
                throw Errors.conflict("BID_EXPIRED", company != null ? company.displayName() : sellerId);
            }
        }
        Set<String> failed = reAward ? new HashSet<>(rfq.getAward().getFailedLineIds()) : null;
        // I11 under a split: a re-award tops a line up to its quantity, other sellers' live awards still count
        Map<String, BigDecimal> perLine = new HashMap<>();
        if (reAward) {
            for (Award a : store.awardsOfRfq(rfq.getId())) {
                if (!Award.FAILED.equals(a.getStatus())) {
                    a.getLines().forEach(l -> perLine.merge(l.rfqLineId(), l.quantity(), BigDecimal::add));
                }
            }
        }
        for (Rfq.PlanLine p : plan) {
            Rfq.RfqLine line = rfq.line(p.rfqLineId());
            if (line == null || (failed != null && !failed.contains(line.getId()))) {
                throw Errors.unprocessable("AWARD_LINE_INVALID", p.rfqLineId());
            }
            Bid bid = bids.stream().filter(b -> b.getSellerCompanyId().toString().equals(p.sellerId())).findFirst()
                    .orElseThrow();
            Bid.Line bl = bid.line(p.rfqLineId());
            if (bl == null || !bl.offered() || p.quantity().compareTo(bl.getQuantity()) > 0) {
                throw Errors.unprocessable("AWARD_QTY_EXCEEDED", line.getName());
            }
            // I11 "not less than the offer MOQ" (the projected OfferUpserted.moq; unknown MOQ → no check)
            Offer offer = byId(offers, bl.effectiveOfferId());
            if (offer != null && offer.belowMoq(p.quantity())) {
                String qty = p.quantity().stripTrailingZeros().toPlainString();
                throw Errors.unprocessable("OFFER_QTY_RULE", line.getName() + ": " + qty + " < MOQ " + offer.moq());
            }
            BigDecimal total = perLine.merge(line.getId(), p.quantity(), BigDecimal::add);
            if (total.compareTo(line.getQuantity()) > 0) {
                throw Errors.unprocessable("AWARD_QTY_EXCEEDED", line.getName());
            }
            if (line.descriptive() && (p.mappedProductId() == null || p.mappedProductId().isBlank())) {
                throw Errors.unprocessable("FREE_TEXT_UNMAPPED", line.getName());
            }
        }
    }

    private Award.Line awardLine(Rfq.RfqLine rl, Bid.Line bl, BidMath.PlanOrderLine pl, Map<UUID, Offer> offers,
                                 Map<UUID, Product> products) {
        String offerId = bl.effectiveOfferId();
        Offer offer = byId(offers, offerId);
        String productId = rl.descriptive() ? pl.mappedProductId()
                : bl.getSubstitute() != null && offer != null && offer.masterProductId() != null
                ? offer.masterProductId().toString() : Objects.requireNonNullElse(rl.getMasterProductId(),
                offer == null || offer.masterProductId() == null ? null : offer.masterProductId().toString());
        Product mapped = rl.descriptive() ? byId(products, pl.mappedProductId()) : null;
        String name = mapped != null ? mapped.name()
                : bl.getSubstitute() != null ? rl.getName() + " (" + bl.getSubstitute().name() + ")"
                : Objects.requireNonNullElse(bl.getName(), rl.getName());
        String sku = bl.getSubstitute() != null ? bl.getSubstitute().sku() : offer == null ? null : offer.sku();
        // GTIN of the product actually delivered (RfqAwarded v2 lines[].gtin), null when unknown — never the SKU
        Product delivered = mapped != null ? mapped : byId(products, productId);
        String gtin = delivered != null && delivered.gtin() != null && !delivered.gtin().isBlank() ? delivered.gtin()
                : bl.getSubstitute() == null && !rl.descriptive() ? rl.getGtin() : null;
        return new Award.Line(rl.getId(), offerId, productId, sku, name, gtin == null || gtin.isBlank() ? null : gtin,
                rl.getUnit(), pl.quantity(), bl.effectivePrice(), Cents.str(pl.value()), rl.getTargetPrice());
    }

    // ================================================================== helpers

    Rfq own(Optional<Rfq> rfq, UUID buyer) {
        Rfq value = rfq.orElseThrow(() -> Errors.notFound("RFQ"));
        if (!value.getBuyerCompanyId().equals(buyer)) {
            throw Errors.notFound("RFQ");
        }
        return value;
    }

    /** Null-safe lookup: ids that are not UUIDs match nothing (the directory returns immutable maps). */
    private static <V> V byId(Map<UUID, V> map, String id) {
        UUID key = RfqViews.uuid(id);
        return key == null ? null : map.get(key);
    }

    private static boolean has(JsonNode node, String field) {
        return node != null && node.has(field) && !node.get(field).isNull();
    }

    static Comparator<Rfq> newestFirst() {
        return Comparator.comparing(Rfq::getCreatedAt).reversed();
    }
}
