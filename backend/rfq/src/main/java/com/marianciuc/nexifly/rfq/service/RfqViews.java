package com.marianciuc.nexifly.rfq.service;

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
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Projections of the aggregates for the two sides (note 23 §10): the buyer sees all bids (prices only after the
 * deadline unless early award is on), a seller sees the tender (target price only when VISIBLE), its own bid and
 * counter-offer — never competitors.
 */
@Component
public class RfqViews {

    static final String BOARD_SCOPE_INVITED = "INVITED";
    static final String BOARD_SCOPE_PUBLIC = "PUBLIC";

    private final RfqStore store;
    private final DirectoryStore directory;

    public RfqViews(RfqStore store, DirectoryStore directory) {
        this.store = store;
        this.directory = directory;
    }

    // ================================================================== comparison input

    static List<BidMath.LineRef> lineRefs(Rfq rfq) {
        return rfq.getLines().stream().map(l -> new BidMath.LineRef(l.getId(), l.getQuantity(), l.getTargetPrice()))
                .toList();
    }

    static List<BidMath.LineRef> lineRefs(Rfq rfq, Collection<String> onlyIds) {
        return lineRefs(rfq).stream().filter(l -> onlyIds.contains(l.id())).toList();
    }

    /** Bids as compared by the buyer (submitted ones; drafts never). */
    List<BidMath.Quote> quotes(List<Bid> bids, Map<UUID, Company> sellers, Instant now) {
        return bids.stream().filter(b -> !Bid.DRAFT.equals(b.getStatus())).map(b -> quote(b, sellers, now)).toList();
    }

    static BidMath.Quote quote(Bid b, Map<UUID, Company> sellers, Instant now) {
        Company c = sellers.getOrDefault(b.getSellerCompanyId(), Company.unknown(b.getSellerCompanyId()));
        List<BidMath.QuoteLine> lines = b.offeredLines().stream()
                .map(l -> new BidMath.QuoteLine(l.getRfqLineId(), Cents.of(l.effectivePrice()), l.getQuantity(),
                        l.getSubstitute() != null)).toList();
        Bid.Delivery d = b.getDelivery();
        Map<String, Long> perLine = d == null || d.perLine() == null ? null : d.perLine().entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, e -> Cents.of(e.getValue())));
        boolean awardable = !Bid.NOT_AWARDABLE.contains(b.getStatus()) && !b.expiredAt(now) && !c.blocked();
        return new BidMath.Quote(b.getSellerCompanyId().toString(), c.displayName(), lines,
                d == null ? 0 : Cents.of(d.total()), d == null || d.base() == null ? null : Cents.of(d.base()),
                perLine, c.reliabilityOrNew(), b.leadTimeDays(), awardable);
    }

    Map<UUID, Company> sellersOf(List<Bid> bids) {
        return directory.companies(bids.stream().map(Bid::getSellerCompanyId).collect(Collectors.toSet()));
    }

    // ================================================================== buyer

    public Dto.BuyerRfq buyerView(Rfq rfq, Instant now) {
        List<Bid> bids = rfq.getStatus().equals(Rfq.DRAFT) ? List.of() : store.bidsOfRfq(rfq.getId());
        Counter counter = rfq.getCounterId() == null ? null : store.findCounter(rfq.getCounterId()).orElse(null);
        List<Award> awards = rfq.getAward() == null ? List.of() : store.awardsOfRfq(rfq.getId());
        return buyerView(rfq, bids, counter, awards, now);
    }

    Dto.BuyerRfq buyerView(Rfq rfq, List<Bid> bids, Counter counter, List<Award> awards, Instant now) {
        Map<UUID, Company> sellers = sellersOf(bids);
        boolean pricesHidden = Rfq.PUBLISHED.equals(rfq.getStatus()) && !rfq.isEarlyAward();
        Set<UUID> productIds = new HashSet<>();
        bids.forEach(b -> b.getLines().forEach(l -> {
            UUID id = uuid(l.getProductId());
            if (id != null) {
                productIds.add(id);
            }
        }));
        Map<UUID, Product> products = directory.products(productIds);
        Map<UUID, Offer> offers = directory.offers(bids.stream().flatMap(b -> b.getLines().stream())
                .map(l -> uuid(l.effectiveOfferId())).filter(Objects::nonNull).collect(Collectors.toSet()));
        List<Dto.BuyerBid> buyerBids = bids.stream().filter(b -> !Bid.DRAFT.equals(b.getStatus()))
                .map(b -> buyerBid(rfq, b, sellers, products, offers, pricesHidden, now)).toList();
        Dto.BuyerCounter buyerCounter = counter == null ? null : buyerCounter(counter, sellers, now);
        Dto.BuyerAwardResult award = rfq.getAward() == null ? null : awardResult(rfq.getAward(), awards);
        return new Dto.BuyerRfq(rfq.getId().toString(), rfq.getNumber(), rfq.getStatus(), rfq.getCreatedAt(),
                rfq.getPublishedAt(), rfq.getTitle(), rfq.getDeadline(), rfq.getCurrency(), rfq.getScope(),
                rfq.isTargetPriceVisible(), rfq.isPartialQuantities(), rfq.isSubstitutesAllowed(),
                rfq.isAwardPerLine(), rfq.isEarlyAward(), rfq.getCategory(), rfq.getDeliveryLocationId(),
                rfq.getDeliveryBy(), rfq.getLines(), rfq.getInvitedSellerIds(), rfq.getReachCount(),
                rfq.getQuestions().stream().map(q -> new Dto.BuyerRfqQuestion(q.getId(), q.getLineId(), q.getText(),
                        q.getAuthor(), q.getAskedAt(), q.getAnswer(), q.getAnsweredAt())).toList(),
                buyerBids, buyerCounter, rfq.getWeights(), rfq.getShortlist(), rfq.getMode(), rfq.getPlan(),
                rfq.getDeliveryRequote(), award, rfq.getCancel());
    }

    private Dto.BuyerBid buyerBid(Rfq rfq, Bid b, Map<UUID, Company> sellers, Map<UUID, Product> products,
                                  Map<UUID, Offer> offers, boolean pricesHidden, Instant now) {
        Company c = sellers.getOrDefault(b.getSellerCompanyId(), Company.unknown(b.getSellerCompanyId()));
        List<Dto.BuyerBidLine> lines = b.offeredLines().stream().map(l -> {
            Rfq.RfqLine rl = rfq.line(l.getRfqLineId());
            Dto.ProductRef proposed = null;
            if (rl != null && rl.descriptive() && l.getProductId() != null) {
                Product p = products.get(uuid(l.getProductId()));
                proposed = new Dto.ProductRef(l.getProductId(),
                        p != null ? p.name() : Objects.requireNonNullElse(l.getProductName(), l.getName()));
            }
            Dto.BidSubstituteRef sub = l.getSubstitute() == null ? null
                    : new Dto.BidSubstituteRef(l.getSubstitute().name(), l.getSubstitute().reason());
            UUID offerId = uuid(l.effectiveOfferId());
            Offer offer = offerId == null ? null : offers.get(offerId);
            return new Dto.BuyerBidLine(l.getRfqLineId(), pricesHidden ? "0.00" : l.effectivePrice(),
                    l.getQuantity(), sub, proposed, offer == null ? null : offer.moq());
        }).toList();
        Bid.Delivery d = b.getDelivery();
        if (pricesHidden && d != null) {
            d = new Bid.Delivery(d.pallets(), d.distanceKm(), "0.00", d.fuelSurchargePct(), "0.00", d.window(),
                    "0.00", "0.00", "0.00", Map.of(), d.estimated(), null, d.source());
        }
        return new Dto.BuyerBid(b.getId().toString(), rfq.getId().toString(), b.getSellerCompanyId().toString(),
                c.displayName(), Objects.requireNonNullElse(c.city(), ""), c.reliabilityOrNew(),
                c.onTimePct() == null ? 0 : c.onTimePct(), c.claimsPct() == null ? 0 : c.claimsPct(),
                b.leadTimeDays(), b.getSubmittedAt(), b.getValidUntil(), b.getStatus(), lines, d,
                b.expiredAt(now), c.blocked());
    }

    private Dto.BuyerCounter buyerCounter(Counter c, Map<UUID, Company> sellers, Instant now) {
        Company seller = sellers.getOrDefault(c.getSellerCompanyId(), directory.companyOrUnknown(c.getSellerCompanyId()));
        return new Dto.BuyerCounter(c.getId().toString(), c.getSellerCompanyId().toString(), seller.displayName(),
                counterStatus(c, now), c.getCreatedAt(), c.getDueAt(),
                c.getLines().stream().map(l -> new Dto.BuyerCounterLine(l.rfqLineId(), l.name(), l.myPrice(),
                        l.buyerPrice())).toList(), c.getComment());
    }

    static String counterStatus(Counter c, Instant now) {
        return Counter.OPEN.equals(c.getStatus()) && !c.getDueAt().isAfter(now) ? Counter.EXPIRED : c.getStatus();
    }

    static Dto.BuyerAwardResult awardResult(Rfq.AwardResult a, List<Award> awards) {
        Map<String, Award> byId = awards.stream().collect(Collectors.toMap(x -> x.getId().toString(), x -> x));
        List<String> orderIds = a.getAwardIds().stream().map(id -> {
            Award award = byId.get(id);
            return award != null && award.getOrderId() != null ? award.getOrderId().toString() : id;
        }).toList();
        return new Dto.BuyerAwardResult(a.getAt(), a.getMode(), orderIds, a.getTotalNet(), a.getBestWholeNet(),
                a.getBestWholeSeller(), a.getTargetNet(), a.getFailedLineIds());
    }

    // ================================================================== award orders (PurchaseOrder)

    public List<Dto.PurchaseOrder> purchaseOrders(Rfq rfq, List<Award> awards) {
        Company buyer = directory.companyOrUnknown(rfq.getBuyerCompanyId());
        Map<UUID, Company> sellers = directory.companies(awards.stream().map(Award::getSellerCompanyId)
                .collect(Collectors.toSet()));
        return awards.stream().map(a -> purchaseOrder(rfq, a, buyer,
                sellers.getOrDefault(a.getSellerCompanyId(), Company.unknown(a.getSellerCompanyId())))).toList();
    }

    static Dto.PurchaseOrder purchaseOrder(Rfq rfq, Award a, Company buyer, Company seller) {
        long goods = Cents.of(a.getGoodsNet());
        long delivery = Cents.of(a.getDeliveryNet());
        long vat = Cents.vat(goods + delivery, BidMath.VAT_RATE);
        String status = Award.FAILED.equals(a.getStatus()) && !"CANCELLED_OUT_OF_STOCK".equals(a.getOrderStatus())
                ? "CANCELLED" : a.getOrderStatus();
        return new Dto.PurchaseOrder(
                a.getOrderId() != null ? a.getOrderId().toString() : a.getId().toString(),
                Objects.requireNonNullElse(a.getOrderNumber(), ""), rfq.getId().toString(), status,
                a.isRiskReview(),
                new Dto.SellerSummary(seller.id().toString(), seller.displayName(),
                        Objects.requireNonNullElse(seller.city(), ""), Objects.requireNonNullElse(seller.nip(), ""),
                        seller.reliabilityOrNew()),
                a.getCreatedAt(), Objects.requireNonNullElse(buyer.name(), ""), location(rfq, buyer),
                new Dto.Window(a.getWindowStart(), a.getWindowEnd()),
                a.getLines().stream().map(l -> new Dto.PurchaseOrderLine(l.offerId(), l.masterProductId(),
                        l.productName(), Objects.requireNonNullElse(l.gtin(), ""), l.quantity(), l.unit(),
                        l.unitPrice(), "przetarg", l.lineNet())).toList(),
                Cents.str(goods), Cents.str(delivery), Cents.str(vat), Cents.str(goods + delivery + vat), "0.00",
                a.getCreatedAt().plus(Duration.ofHours(48)), List.of(),
                a.getHistory().stream().map(h -> new Dto.OrderHistoryEntry(h.status(), h.at(), h.note())).toList());
    }

    static Dto.DeliveryLocation location(Rfq rfq, Company buyer) {
        String city = Objects.requireNonNullElse(buyer.locationCity(), Objects.requireNonNullElse(buyer.city(), ""));
        return new Dto.DeliveryLocation(Objects.requireNonNullElse(rfq.getDeliveryLocationId(),
                Objects.requireNonNullElse(buyer.locationId(), "")),
                Objects.requireNonNullElse(buyer.locationName(), "Adres główny"),
                Objects.requireNonNullElse(buyer.locationAddress(), ""), city, true);
    }

    // ================================================================== seller

    /** Top-level category labels the seller offers in (directory + projection of its active offers). */
    Set<String> sellerCategories(Company seller) {
        Set<String> cats = new HashSet<>();
        Stream.concat(seller.categories().stream(), directory.sellerCategories(seller.id()).stream())
                .map(RfqViews::topCategory).map(s -> s.toLowerCase(Locale.ROOT)).forEach(cats::add);
        return cats;
    }

    /** Display labels of the seller's top-level categories (original casing, case-insensitive dedupe). */
    List<String> sellerCategoryLabels(Company seller) {
        Map<String, String> labels = new java.util.TreeMap<>();
        Stream.concat(seller.categories().stream(), directory.sellerCategories(seller.id()).stream())
                .map(RfqViews::topCategory).filter(s -> !s.isEmpty())
                .forEach(s -> labels.putIfAbsent(s.toLowerCase(Locale.ROOT), s));
        return List.copyOf(labels.values());
    }

    static String topCategory(String category) {
        if (category == null) {
            return "";
        }
        int i = category.indexOf('›');
        return (i < 0 ? category : category.substring(0, i)).trim();
    }

    /** I1 / §5.1: who may see a published tender. */
    static boolean visibleToSeller(Rfq rfq, UUID seller, Set<String> sellerCats, boolean hasBid) {
        if (Rfq.DRAFT.equals(rfq.getStatus()) || seller.equals(rfq.getBuyerCompanyId())) {
            return false;
        }
        if (hasBid || rfq.getInvitedSellerIds().contains(seller.toString())) {
            return true;
        }
        return switch (rfq.getScope()) {
            case "PUBLIC" -> true;
            case "INVITED" -> false;
            default -> rfqCategories(rfq).stream().anyMatch(sellerCats::contains);
        };
    }

    static Set<String> rfqCategories(Rfq rfq) {
        Set<String> cats = new HashSet<>();
        cats.add(topCategory(rfq.getCategory()).toLowerCase(Locale.ROOT));
        rfq.getLines().forEach(l -> cats.add(topCategory(l.getCategory()).toLowerCase(Locale.ROOT)));
        cats.remove("");
        return cats;
    }

    public Dto.SellerRfq sellerView(Rfq rfq, UUID seller, List<Offer> sellerOffers, Map<UUID, Product> products) {
        Company buyer = directory.companyOrUnknown(rfq.getBuyerCompanyId());
        Dto.DeliveryLocation loc = location(rfq, buyer);
        String city = loc.city().replaceFirst("^\\d{2}-\\d{3}\\s*", "");
        String scope = rfq.getInvitedSellerIds().contains(seller.toString()) ? "INVITATION"
                : "PUBLIC".equals(rfq.getScope()) ? "PUBLIC" : "CATEGORY";
        List<Dto.SellerRfqLine> lines = rfq.getLines().stream().map(l -> new Dto.SellerRfqLine(l.getId(), l.getName(),
                l.getQuantity(), l.getUnit(), rfq.getDeliveryBy(), l.descriptive(),
                matchOffer(l, sellerOffers, products),
                rfq.isTargetPriceVisible() ? l.getTargetPrice() : null)).toList();
        List<Dto.SellerRfqQuestion> questions = rfq.getQuestions().stream()
                .map(q -> new Dto.SellerRfqQuestion(q.getId(), q.getLineId(), q.getText(),
                        seller.equals(q.getAuthorCompanyId()) ? q.getAuthor() : "", q.getAnswer(), q.getAskedAt(),
                        q.getAnsweredAt())).toList();
        return new Dto.SellerRfq(rfq.getId().toString(), rfq.getNumber(), rfq.getTitle(), buyer.displayName(),
                Objects.requireNonNullElse(buyer.legalName(), buyer.displayName()), city,
                city + (buyer.locationName() == null ? "" : " (" + buyer.locationName() + ")"), scope,
                rfq.getStatus(), rfq.getCategory(), rfq.getDeadline(), rfq.getCurrency(), rfq.isPartialQuantities(),
                rfq.isSubstitutesAllowed(), rfq.isAwardPerLine(), 1, rfq.isTargetPriceVisible(), lines, questions);
    }

    /** The seller's own offer for a catalog line: same master product (active first), then the same GTIN. */
    static String matchOffer(Rfq.RfqLine line, List<Offer> offers, Map<UUID, Product> products) {
        if (line.descriptive()) {
            return null;
        }
        UUID product = uuid(line.getMasterProductId());
        List<Offer> candidates = new ArrayList<>(offers.stream()
                .filter(o -> o.masterProductId() != null && o.masterProductId().equals(product)).toList());
        if (candidates.isEmpty() && line.getGtin() != null && !line.getGtin().isBlank()) {
            offers.stream().filter(o -> {
                Product p = products.get(o.masterProductId());
                return p != null && line.getGtin().equals(p.gtin());
            }).forEach(candidates::add);
        }
        return candidates.stream().sorted((a, b) -> Boolean.compare(b.active(), a.active())).findFirst()
                .map(o -> o.id().toString()).orElse(null);
    }

    public Dto.SellerBid sellerBid(Bid b, Rfq rfq, Company buyer, Counter openCounter) {
        long goods = b.offeredLines().stream().mapToLong(l -> Cents.times(Cents.of(l.effectivePrice()), l.getQuantity()))
                .sum();
        long delivery = b.getDelivery() == null ? 0 : Cents.of(b.getDelivery().total());
        return new Dto.SellerBid(b.getId().toString(), rfq.getId().toString(), rfq.getNumber(), rfq.getTitle(),
                buyer.displayName(), b.getStatus(),
                b.getLines().stream().map(l -> new Dto.BidLine(l.getRfqLineId(), l.getName(), l.getOfferId(),
                        l.getUnitPrice(), l.getQuantity(), l.getLeadTimeDays(), l.isSkipped(), l.getSubstitute()))
                        .toList(),
                b.getValidUntil(), b.getWarehouseId(), b.getNotes(), Dto.DeliveryQuote.of(b.getDelivery()),
                Cents.str(goods + delivery), b.getSubmittedAt(),
                openCounter == null ? null : openCounter.getId().toString(), b.getOrderNumber());
    }

    public Dto.CounterOffer counterOffer(Counter c, Rfq rfq, Company buyer, Instant now) {
        return new Dto.CounterOffer(c.getId().toString(), c.getBidId().toString(), rfq.getId().toString(),
                rfq.getTitle(), buyer.displayName(), counterStatus(c, now), c.getDueAt(), c.getCreatedAt(),
                counterLines(c), c.getPolicyMinMarginPct(), answers(c), answerComment(c));
    }

    public Dto.CounterOfferView counterOfferView(Counter c, Rfq rfq, Company buyer, Instant now) {
        return new Dto.CounterOfferView(c.getId().toString(), c.getBidId().toString(), rfq.getId().toString(),
                rfq.getTitle(), buyer.displayName(), counterStatus(c, now), c.getDueAt(), c.getCreatedAt(),
                counterLines(c), c.getPolicyMinMarginPct(), answers(c), answerComment(c),
                new Dto.OtherLines(c.getOtherRevenue(), c.getOtherCost()),
                c.getAnswers() == null ? null : new Dto.CounterDraft(answers(c), answerComment(c)));
    }

    private static List<Dto.CounterLine> counterLines(Counter c) {
        return c.getLines().stream().map(l -> new Dto.CounterLine(l.rfqLineId(), l.name(), l.myPrice(),
                l.buyerPrice(), l.quantity(), l.unitCost())).toList();
    }

    private static List<Dto.CounterLineAnswer> answers(Counter c) {
        return c.getAnswers() == null ? null : c.getAnswers().stream()
                .map(a -> new Dto.CounterLineAnswer(a.rfqLineId(), a.answer(), a.newPrice())).toList();
    }

    private static String answerComment(Counter c) {
        return c.getAnswers() == null ? c.getComment() : Objects.requireNonNullElse(c.getAnswerComment(), "");
    }

    // ================================================================== misc

    static UUID uuid(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static BigDecimal qty(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value.stripTrailingZeros().scale() < 0
                ? value.setScale(0, java.math.RoundingMode.UNNECESSARY) : value.stripTrailingZeros();
    }

    static <K, V> Map<K, V> ordered() {
        return new LinkedHashMap<>();
    }
}
