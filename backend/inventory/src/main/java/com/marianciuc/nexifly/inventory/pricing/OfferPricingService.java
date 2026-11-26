package com.marianciuc.nexifly.inventory.pricing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.catalog.OfferPriceHistoryRepository;
import com.marianciuc.nexifly.inventory.catalog.OfferViews;
import com.marianciuc.nexifly.inventory.catalog.dto.SellerDtos;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.stock.Batch;
import com.marianciuc.nexifly.inventory.stock.BatchRepository;
import com.marianciuc.nexifly.inventory.stock.Warehouse;
import com.marianciuc.nexifly.inventory.stock.WarehouseRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** SCR-203 offer card: detail with pricing extras, price / tiers / margin override / packaging (vault 35, WP-28). */
@Service
public class OfferPricingService {

    private static final Set<String> MODES = Set.of("manual", "rule");
    private static final Set<String> OVERRIDE_REASONS = Set.of("CLEARANCE", "EXPIRING_BATCH", "STRATEGIC");
    private static final Pattern DIMENSIONS = Pattern.compile("(\\d+)\\D+(\\d+)\\D+(\\d+)");

    private final PricingSupport support;
    private final OfferViews offerViews;
    private final OfferPriceHistoryRepository priceHistory;
    private final MarginOverrideRepository overrides;
    private final MarkupRuleRepository rules;
    private final PriceListRepository priceLists;
    private final PriceContractRepository contracts;
    private final BatchRepository batches;
    private final WarehouseRepository warehouses;

    public OfferPricingService(PricingSupport support, OfferViews offerViews, OfferPriceHistoryRepository priceHistory,
                               MarginOverrideRepository overrides, MarkupRuleRepository rules,
                               PriceListRepository priceLists, PriceContractRepository contracts,
                               BatchRepository batches, WarehouseRepository warehouses) {
        this.support = support;
        this.offerViews = offerViews;
        this.priceHistory = priceHistory;
        this.overrides = overrides;
        this.rules = rules;
        this.priceLists = priceLists;
        this.contracts = contracts;
        this.batches = batches;
        this.warehouses = warehouses;
    }

    // ---------------------------------------------------------------- GET /seller/offers/{id}

    @Transactional(readOnly = true)
    public PricingDtos.OfferDetail detail(String offerId) {
        Offer offer = support.ownOffer(offerId);
        SellerDtos.SellerOffer view = offerViews.toSellerOffer(offer);
        var today = support.today();

        PricingDtos.OfferMarginOverride override = activeOverride(offer.getId())
                .map(o -> new PricingDtos.OfferMarginOverride(o.getReason(), o.getValidUntil().toString(), o.getComment(),
                        o.getApprovedBy(), o.getApprovedAt().toString(), Dec.money(o.getNetPrice())))
                .orElse(null);

        List<PricingDtos.PriceHistoryEntry> history = priceHistory.findByOfferIdOrderByAtAsc(offer.getId()).stream()
                .sorted(Comparator.comparing(com.marianciuc.nexifly.inventory.catalog.OfferPriceHistory::getAt).reversed())
                .map(h -> new PricingDtos.PriceHistoryEntry(h.getAt().toString(), Dec.money(h.getNetPrice()),
                        h.getSource(), h.getByUser(), h.getEvent()))
                .toList();

        PricingDtos.OfferPackaging packaging = new PricingDtos.OfferPackaging(offer.getUnitsPerCarton(),
                offer.getCartonsPerPallet(), weight(offer.getGrossWeightKg()), offer.getDimensionsMm());

        List<PricingDtos.ChannelPrice> channels = new ArrayList<>();
        for (PriceList list : priceLists.findBySellerCompanyIdOrderByCreatedAtAscIdAsc(offer.getSellerCompanyId())) {
            if (!"ACTIVE".equals(PricingMath.priceListStatus(list.getValidTo(), list.isDraft(), today))) {
                continue;
            }
            int buyers = list.buyers().size();
            for (PriceList.Item item : list.getItems()) {
                if (item.getOfferId().equals(offer.getId())) {
                    channels.add(new PricingDtos.ChannelPrice("priceList", list.getId().toString(), list.getName(),
                            Dec.money(item.getNetPrice()), null, buyers == 0 ? null : buyers,
                            list.getValidTo() == null ? null : list.getValidTo().toString()));
                }
            }
        }
        for (PriceContract c : contracts.findBySellerCompanyIdOrderByCreatedAtDescIdAsc(offer.getSellerCompanyId())) {
            if ("ENDED".equals(PricingMath.contractStatus(c.getValidFrom(), c.getValidTo(), c.isEnded(), today))) {
                continue;
            }
            for (PriceContract.Line line : c.getLines()) {
                if (line.getOfferId().equals(offer.getId())) {
                    channels.add(new PricingDtos.ChannelPrice("contract", c.getId().toString(), c.getBuyerName(),
                            Dec.money(line.getNetPrice()), line.getMinQty(), 1, c.getValidTo().toString()));
                }
            }
        }
        PricingDtos.ChannelPrice lowest = null;
        for (PricingDtos.ChannelPrice ch : channels) {
            if (lowest == null || new BigDecimal(ch.netPrice()).compareTo(new BigDecimal(lowest.netPrice())) < 0) {
                lowest = ch;
            }
        }

        MarkupRule rule = PricingMath.ruleFor(view.id(), view.category(),
                rules.findBySellerCompanyIdOrderByCreatedAtAscIdAsc(offer.getSellerCompanyId()));

        return new PricingDtos.OfferDetail(view, offer.getPriceMode(), override, history, stock(offer.getId()),
                offer.getLeadTimeDays(), packaging, channels, rule == null ? null : MarkupRuleService.toDto(rule), lowest);
    }

    private List<PricingDtos.OfferWarehouseStock> stock(UUID offerId) {
        Map<UUID, int[]> perWarehouse = new LinkedHashMap<>();
        for (Batch b : batches.findByOfferId(offerId)) {
            int[] acc = perWarehouse.computeIfAbsent(b.getWarehouseId(), k -> new int[2]);
            acc[0] += b.available();
            acc[1] += b.getReserved();
        }
        if (perWarehouse.isEmpty()) {
            return List.of();
        }
        return warehouses.findByIdIn(perWarehouse.keySet()).stream()
                .sorted(Comparator.comparing(Warehouse::getCode))
                .map(w -> new PricingDtos.OfferWarehouseStock(w.getCode(), w.getName(), perWarehouse.get(w.getId())[0],
                        perWarehouse.get(w.getId())[1]))
                .toList();
    }

    private java.util.Optional<MarginOverride> activeOverride(UUID offerId) {
        var today = support.today();
        return overrides.findFirstByOfferIdOrderByApprovedAtDesc(offerId).filter(o -> !o.getValidUntil().isBefore(today));
    }

    private static BigDecimal decimalOrNull(String raw) {
        try {
            return Dec.parseOrNull(raw);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static String weight(BigDecimal kg) {
        if (kg == null) {
            return "0.00";
        }
        BigDecimal stripped = kg.stripTrailingZeros();
        return (stripped.scale() <= 2 ? kg.setScale(2, RoundingMode.HALF_UP) : stripped).toPlainString();
    }

    // ---------------------------------------------------------------- PUT /price

    @Transactional
    public SellerDtos.SellerOffer savePrice(String offerId, PricingDtos.SaveOfferPriceInput input) {
        Offer offer = support.ownOffer(offerId);
        String mode = input == null || input.mode() == null ? "manual" : input.mode();
        if (!MODES.contains(mode)) {
            throw new ValidationException("PRICING_INVALID_MODE", "mode must be manual or rule");
        }
        BigDecimal price;
        if ("rule".equals(mode)) {
            PricingSupport.OfferInfo info = support.info(offer);
            MarkupRule rule = PricingMath.ruleFor(offer.getId().toString(), info.category(),
                    rules.findBySellerCompanyIdOrderByCreatedAtAscIdAsc(offer.getSellerCompanyId()));
            price = rule == null
                    ? PricingMath.applyMarkup(offer.getUnitCost(), PricingMath.DEFAULT_MARKUP_PCT, PricingMath.DEFAULT_ROUNDING)
                    : PricingMath.applyMarkup(offer.getUnitCost(), rule.getMarkupPct(), rule.getRounding());
        } else {
            price = PricingSupport.price(input.netPrice(), "netPrice");
        }
        requireMargin(offer, price);
        support.writeBasePrice(offer, price, "rule".equals(mode) ? "MARKUP_RULE" : "MANUAL", mode, mode);
        return offerViews.toSellerOffer(offer);
    }

    /** 422 MARGIN_BELOW_MIN below 5 % unless an approved, unexpired override covers the price. */
    private void requireMargin(Offer offer, BigDecimal price) {
        if (!PricingMath.belowMinimum(price, offer.getUnitCost())) {
            return;
        }
        boolean covered = activeOverride(offer.getId()).map(o -> o.covers(price, support.today())).orElse(false);
        if (!covered) {
            throw PricingSupport.marginError(List.of(
                    PricingSupport.violation(offer, support.info(offer).productName(), price)));
        }
    }

    // ---------------------------------------------------------------- PUT /tiers

    @Transactional
    public SellerDtos.SellerOffer saveTiers(String offerId, PricingDtos.SaveTiersInput input) {
        Offer offer = support.ownOffer(offerId);
        List<SellerDtos.PriceTierValue> raw = input == null || input.tiers() == null ? List.of() : input.tiers();
        if (raw.isEmpty()) {
            throw new ValidationException("TIERS_NOT_MONOTONIC", "At least the base tier is required");
        }
        List<Offer.Tier> tiers = new ArrayList<>();
        for (SellerDtos.PriceTierValue t : raw) {
            BigDecimal p = decimalOrNull(t.unitPrice());
            if (p == null || p.signum() <= 0 || t.minQty() < 1) {
                throw new ValidationException("TIERS_NOT_MONOTONIC", "Tier quantities must be ≥ 1 and prices > 0");
            }
            Offer.Tier prev = tiers.isEmpty() ? null : tiers.getLast();
            BigDecimal scaled = p.setScale(2, RoundingMode.HALF_UP);
            if (prev != null && (t.minQty() <= prev.minQty() || scaled.compareTo(prev.unitPrice()) >= 0)) {
                throw new ValidationException("TIERS_NOT_MONOTONIC",
                        "Quantities must increase and prices must decrease");
            }
            tiers.add(new Offer.Tier(t.minQty(), scaled));
        }
        if (tiers.getFirst().minQty() != 1) {
            throw new ValidationException("TIERS_NOT_MONOTONIC", "The first tier (base price) must start at 1");
        }
        // The cheapest tier decides whether the table respects the minimum margin.
        requireMargin(offer, tiers.getLast().unitPrice());
        BigDecimal base = tiers.getFirst().unitPrice();
        offer.tiers(tiers);
        offer.setNetPrice(base);
        support.touch(offer, "tiers", base, offer.getPriceSource());
        return offerViews.toSellerOffer(offer);
    }

    // ---------------------------------------------------------------- POST /margin-override

    @Transactional
    public SellerDtos.SellerOffer overrideMargin(String offerId, PricingDtos.OverrideMarginInput input) {
        Offer offer = support.ownOffer(offerId);
        if (input == null || input.reason() == null || !OVERRIDE_REASONS.contains(input.reason())) {
            throw new ValidationException("MARGIN_OVERRIDE_INVALID", "reason must be CLEARANCE, EXPIRING_BATCH or STRATEGIC");
        }
        BigDecimal price = PricingSupport.price(input.netPrice(), "netPrice");
        var validUntil = PricingSupport.date(input.validUntil(), "validUntil", true);
        if (validUntil.isBefore(support.today())) {
            throw new ValidationException("MARGIN_OVERRIDE_INVALID", "validUntil is in the past");
        }
        // Note 35 §3: a price below cost (g < 0) only for clearing an expiring batch.
        if (price.compareTo(offer.getUnitCost()) < 0 && !"EXPIRING_BATCH".equals(input.reason())) {
            throw new ValidationException("MARGIN_OVERRIDE_BELOW_COST",
                    "A price below cost requires the EXPIRING_BATCH reason");
        }
        MarginOverride o = new MarginOverride();
        o.setId(UUID.randomUUID());
        o.setOfferId(offer.getId());
        o.setReason(input.reason());
        o.setValidUntil(validUntil);
        o.setComment(input.comment() == null ? "" : input.comment().strip());
        o.setNetPrice(price);
        o.setApprovedBy(Caller.actor());
        o.setApprovedAt(support.now());
        overrides.save(o);
        support.writeBasePrice(offer, price, "MANUAL", "manual", "override");
        support.publish("Offer", offer.getId(), "OfferMarginOverridden", Map.of(
                "offerId", offer.getId().toString(),
                "sellerCompanyId", offer.getSellerCompanyId().toString(),
                "netPrice", Dec.money(price),
                "marginPct", PricingMath.marginPct(price, offer.getUnitCost()),
                "reason", o.getReason(),
                "validUntil", validUntil.toString(),
                "approvedBy", o.getApprovedBy()));
        return offerViews.toSellerOffer(offer);
    }

    // ---------------------------------------------------------------- PUT /packaging

    @Transactional
    public SellerDtos.SellerOffer savePackaging(String offerId, PricingDtos.SavePackagingInput input) {
        Offer offer = support.ownOffer(offerId);
        if (input == null || input.packaging() == null || input.moq() == null || input.multiple() == null) {
            throw new ValidationException("PACKAGING_INVALID", "moq, multiple and packaging are required");
        }
        int moq = input.moq();
        int multiple = input.multiple();
        PricingDtos.OfferPackaging p = input.packaging();
        BigDecimal gross = decimalOrNull(p.grossWeightKg());
        if (multiple < 1 || moq < 1 || moq % multiple != 0 || p.unitsPerCarton() < 1 || p.cartonsPerPallet() < 1
                || gross == null || gross.signum() < 0) {
            throw new ValidationException("PACKAGING_INVALID", "MOQ must be a multiple of the order multiple; values must be positive");
        }
        offer.setMoq(moq);
        offer.setMultiple(multiple);
        offer.setUnitsPerCarton(p.unitsPerCarton());
        offer.setCartonsPerPallet(p.cartonsPerPallet());
        offer.setGrossWeightKg(gross.setScale(3, RoundingMode.HALF_UP));
        offer.setDimensionsMm(p.dimensionsMm() == null ? "" : p.dimensionsMm().strip());
        support.touch(offer, null, null, null);
        support.publish("Offer", offer.getId(), "ProductLogisticsProfileChanged", logisticsProfile(offer));
        return offerViews.toSellerOffer(offer);
    }

    /** Note 06 §4.3 payload: packaging levels CARTON (units per carton) and PALLET (cartons per pallet). */
    private Map<String, Object> logisticsProfile(Offer offer) {
        Integer length = null;
        Integer width = null;
        Integer height = null;
        Matcher m = DIMENSIONS.matcher(offer.getDimensionsMm());
        if (m.find()) {
            length = Integer.valueOf(m.group(1));
            width = Integer.valueOf(m.group(2));
            height = Integer.valueOf(m.group(3));
        }
        Map<String, Object> carton = new LinkedHashMap<>();
        carton.put("level", "CARTON");
        carton.put("unitsPerLevel", offer.getUnitsPerCarton());
        carton.put("palletType", null);
        carton.put("lengthMm", length);
        carton.put("widthMm", width);
        carton.put("heightMm", height);
        carton.put("grossWeightKg", weight(offer.getGrossWeightKg()));
        carton.put("stackable", true);
        carton.put("maxStackLayers", null);
        carton.put("thisSideUp", false);
        carton.put("fragile", false);
        Map<String, Object> pallet = new LinkedHashMap<>();
        pallet.put("level", "PALLET");
        pallet.put("unitsPerLevel", offer.getCartonsPerPallet());
        pallet.put("palletType", "EUR");
        pallet.put("lengthMm", 1200);
        pallet.put("widthMm", 800);
        pallet.put("heightMm", null);
        pallet.put("grossWeightKg", weight(offer.getGrossWeightKg().multiply(BigDecimal.valueOf(offer.getCartonsPerPallet()))));
        pallet.put("stackable", false);
        pallet.put("maxStackLayers", null);
        pallet.put("thisSideUp", false);
        pallet.put("fragile", false);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("productId", offer.getId().toString());
        payload.put("offerId", offer.getId().toString());
        payload.put("masterProductId", offer.getMasterProductId().toString());
        payload.put("sellerCompanyId", offer.getSellerCompanyId().toString());
        payload.put("moq", offer.getMoq());
        payload.put("multiple", offer.getMultiple());
        payload.put("packaging", List.of(carton, pallet));
        return payload;
    }
}
