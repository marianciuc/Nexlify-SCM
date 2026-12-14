package com.marianciuc.nexifly.inventory.catalog;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.CatalogCategory;
import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.CatalogPage;
import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.MasterProduct;
import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.OfferTier;
import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.ProductOffer;
import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.ProductParam;
import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.SellerSummary;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.stock.Batch;
import com.marianciuc.nexifly.inventory.stock.BatchRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Buyer-side master catalog: products with their sellers' offers (SCR-101/103, cart refresh, checkout pricing). */
@Service
@Transactional(readOnly = true)
public class BuyerCatalogService {

    /** Master statuses visible in the buyer catalog list. */
    static final Set<MasterProductStatus> LISTED = Set.of(MasterProductStatus.ACTIVE, MasterProductStatus.PROVISIONAL);
    /** Offer statuses visible to buyers (PAUSED is shown as unavailable, DRAFT/ARCHIVED never). */
    static final Set<OfferStatus> VISIBLE_OFFERS = Set.of(OfferStatus.ACTIVE, OfferStatus.PAUSED);
    static final int VAT_RATE = 23;
    static final int COMMISSION_PCT = 3;

    private final MasterProductRepository products;
    private final OfferRepository offers;
    private final SellerProfileRepository sellers;
    private final BatchRepository batches;
    private final CategoryTree categoryTree;
    private final Clock clock;

    public BuyerCatalogService(MasterProductRepository products, OfferRepository offers,
                               SellerProfileRepository sellers, BatchRepository batches, CategoryTree categoryTree,
                               Clock clock) {
        this.products = products;
        this.offers = offers;
        this.sellers = sellers;
        this.batches = batches;
        this.categoryTree = categoryTree;
        this.clock = clock;
    }

    public CatalogPage search(String q, String category, String seller, String availability, String sort) {
        Map<String, Category> cats = categoryTree.all();
        List<com.marianciuc.nexifly.inventory.catalog.MasterProduct> live = products.findByStatusIn(LISTED);
        Context ctx = context(live.stream().map(com.marianciuc.nexifly.inventory.catalog.MasterProduct::getId).toList(), cats);

        String needle = q == null || q.isBlank() ? null : com.marianciuc.nexifly.inventory.catalog.MasterProduct.normalize(q);
        UUID sellerId = Ids.uuidOrNull(seller);
        boolean inStockOnly = "now".equalsIgnoreCase(availability);

        List<MasterProduct> items = new ArrayList<>();
        for (var mp : live) {
            MasterProduct dto = toDto(mp, ctx, cats);
            if (needle != null && !(mp.getNameNormalized().contains(needle)
                    || (mp.getGtin() != null && mp.getGtin().contains(q.trim()))
                    || com.marianciuc.nexifly.inventory.catalog.MasterProduct.normalize(mp.getBrand()).contains(needle))) {
                continue;
            }
            if (category != null && !category.isBlank()
                    && !CategoryTree.pathIds(cats, mp.getCategoryId()).contains(category)) {
                continue;
            }
            if (sellerId != null && dto.offers().stream().noneMatch(o -> o.seller().id().equals(sellerId.toString()))) {
                continue;
            }
            if (inStockOnly && dto.offers().stream().noneMatch(o -> "ACTIVE".equals(o.status()) && o.stock() > 0)) {
                continue;
            }
            items.add(dto);
        }
        Comparator<MasterProduct> byName = Comparator.comparing(m -> m.name().toLowerCase(Locale.ROOT));
        switch (sort == null ? "relevance" : sort) {
            case "priceAsc" -> items.sort(Comparator.comparing(BuyerCatalogService::lowestPrice,
                    Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(byName));
            case "priceDesc" -> items.sort(Comparator.comparing(BuyerCatalogService::lowestPrice,
                    Comparator.nullsLast(Comparator.<BigDecimal>reverseOrder())).thenComparing(byName));
            default -> items.sort(Comparator.comparing((MasterProduct m) -> m.offers().isEmpty()).thenComparing(byName));
        }
        Set<String> activeSellers = new HashSet<>();
        ctx.offersByProduct.values().forEach(list -> list.stream().filter(o -> o.getStatus() == OfferStatus.ACTIVE)
                .forEach(o -> activeSellers.add(o.getSellerCompanyId().toString())));
        List<CatalogCategory> topCategories = cats.values().stream().filter(c -> c.getParentId() == null)
                .sorted(Comparator.comparingInt(Category::getSortOrder))
                .map(c -> new CatalogCategory(c.getId(), c.getName())).toList();
        List<SellerSummary> sellerList = activeSellers.stream()
                .map(id -> seller(ctx.sellers, UUID.fromString(id)))
                .sorted(Comparator.comparing(SellerSummary::name)).toList();
        return new CatalogPage(items, live.size(), activeSellers.size(), topCategories, sellerList);
    }

    public MasterProduct product(String rawId) {
        var mp = products.findById(Ids.uuid(rawId))
                .filter(p -> p.getStatus() != MasterProductStatus.REJECTED)
                .orElseThrow(() -> new NotFoundException("CATALOG_PRODUCT_NOT_FOUND", "Product not found"));
        Map<String, Category> cats = categoryTree.all();
        return toDto(mp, context(List.of(mp.getId()), cats), cats);
    }

    /** Offers by id (cart refresh and checkout pricing). Unknown/invisible ids are skipped. */
    public List<ProductOffer> offersByIds(Collection<String> rawIds) {
        List<UUID> ids = rawIds.stream().map(Ids::uuidOrNull).filter(java.util.Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        List<Offer> found = offers.findAllById(ids).stream().filter(o -> VISIBLE_OFFERS.contains(o.getStatus())).toList();
        Map<UUID, com.marianciuc.nexifly.inventory.catalog.MasterProduct> masters = products.findAllById(
                        found.stream().map(Offer::getMasterProductId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(com.marianciuc.nexifly.inventory.catalog.MasterProduct::getId, Function.identity()));
        Context ctx = context(masters.keySet(), categoryTree.all());
        boolean internal = Caller.hasRole("SYSTEM_INTERNAL");
        Map<UUID, Integer> order = new LinkedHashMap<>();
        for (int i = 0; i < ids.size(); i++) {
            order.put(ids.get(i), i);
        }
        return found.stream().sorted(Comparator.comparing(o -> order.get(o.getId())))
                .map(o -> toOffer(o, masters.get(o.getMasterProductId()), ctx, true, internal)).toList();
    }

    // ------------------------------------------------------------------------------------------------ mapping

    private record Context(Map<UUID, List<Offer>> offersByProduct, Map<UUID, List<Batch>> batchesByOffer,
                           Map<UUID, com.marianciuc.nexifly.inventory.catalog.SellerProfile> sellers) {
    }

    private Context context(Collection<UUID> productIds, Map<String, Category> cats) {
        if (productIds.isEmpty()) {
            return new Context(Map.of(), Map.of(), Map.of());
        }
        List<Offer> candidates = offers.findByMasterProductIdIn(productIds).stream()
                .filter(o -> VISIBLE_OFFERS.contains(o.getStatus())).toList();
        Set<UUID> blocked = sellers.findAllById(candidates.stream().map(Offer::getSellerCompanyId)
                        .collect(Collectors.toSet())).stream()
                .filter(com.marianciuc.nexifly.inventory.catalog.SellerProfile::isBlocked)
                .map(com.marianciuc.nexifly.inventory.catalog.SellerProfile::getCompanyId).collect(Collectors.toSet());
        // Offers of a blocked seller (CompanyBlocked) are not sold.
        List<Offer> all = candidates.stream().filter(o -> !blocked.contains(o.getSellerCompanyId())).toList();
        Map<UUID, List<Offer>> byProduct = all.stream().collect(Collectors.groupingBy(Offer::getMasterProductId));
        Map<UUID, List<Batch>> byOffer = all.isEmpty() ? Map.of()
                : batches.findByOfferIdIn(all.stream().map(Offer::getId).toList()).stream()
                .collect(Collectors.groupingBy(Batch::getOfferId));
        Map<UUID, com.marianciuc.nexifly.inventory.catalog.SellerProfile> sellerMap = sellers.findAllById(
                        all.stream().map(Offer::getSellerCompanyId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(com.marianciuc.nexifly.inventory.catalog.SellerProfile::getCompanyId, Function.identity()));
        return new Context(byProduct, byOffer, sellerMap);
    }

    private MasterProduct toDto(com.marianciuc.nexifly.inventory.catalog.MasterProduct mp, Context ctx,
                                Map<String, Category> cats) {
        List<Offer> list = mp.getStatus() == MasterProductStatus.MERGED ? List.of()
                : ctx.offersByProduct.getOrDefault(mp.getId(), List.of());
        List<ProductOffer> offerDtos = list.stream()
                .map(o -> toOffer(o, mp, ctx, false, false))
                .sorted(Comparator.comparing((ProductOffer o) -> !"ACTIVE".equals(o.status()))
                        .thenComparing(o -> new BigDecimal(o.tiers().getLast().unitPrice())))
                .toList();
        long warehouses = list.stream().flatMap(o -> ctx.batchesByOffer.getOrDefault(o.getId(), List.of()).stream())
                .filter(b -> b.available() > 0).map(Batch::getWarehouseId).distinct().count();
        String status = switch (mp.getStatus()) {
            case PROVISIONAL -> "PROVISIONAL";
            case MERGED -> "MERGED";
            default -> "ACTIVE";
        };
        return new MasterProduct(mp.getId().toString(), mp.getName(), mp.getGtin() == null ? "" : mp.getGtin(),
                CategoryTree.topId(cats, mp.getCategoryId()), CategoryTree.path(cats, mp.getCategoryId()), status,
                Optional.ofNullable(mp.getMergedIntoId()).map(UUID::toString).orElse(null),
                mp.params().stream().map(p -> new ProductParam(p.label(), p.value())).toList(),
                mp.getPhotos(), offerDtos, (int) warehouses);
    }

    private ProductOffer toOffer(Offer o, com.marianciuc.nexifly.inventory.catalog.MasterProduct mp, Context ctx,
                                 boolean extras, boolean internal) {
        List<Batch> stock = ctx.batchesByOffer.getOrDefault(o.getId(), List.of());
        int available = stock.stream().mapToInt(Batch::available).sum();
        List<Offer.Tier> tiers = o.tiers();
        String priceSource = tiers.size() > 1 ? "prog" : "PRICE_LIST".equals(o.getPriceSource()) ? "cennik" : "bazowa";
        LocalDate deliveryFrom = LocalDate.now(clock.withZone(NexlifyTime.ZONE)).plusDays(Math.max(1, o.getLeadTimeDays()));
        String warehouseId = stock.stream().filter(b -> b.available() > 0)
                .collect(Collectors.groupingBy(Batch::getWarehouseId, Collectors.summingInt(Batch::available)))
                .entrySet().stream().max(Map.Entry.comparingByValue()).map(e -> e.getKey().toString()).orElse(null);
        return new ProductOffer(o.getId().toString(), o.getMasterProductId().toString(),
                seller(ctx.sellers, o.getSellerCompanyId()), o.getStatus().name(),
                tiers.stream().map(t -> new OfferTier(t.minQty(), Dec.money(t.unitPrice()))).toList(),
                priceSource, o.getMoq(), o.getMultiple(), available, o.getUnit(), deliveryFrom.toString(),
                o.getWeightKg().doubleValue(),
                extras && mp != null ? mp.getName() : null,
                extras && mp != null ? mp.getGtin() : null,
                extras ? VAT_RATE : null,
                extras ? COMMISSION_PCT : null,
                extras && internal ? Dec.money(o.getUnitCost()) : null,
                extras ? warehouseId : null,
                extras && mp != null ? mp.getCategoryId() : null);
    }

    private static SellerSummary seller(Map<UUID, com.marianciuc.nexifly.inventory.catalog.SellerProfile> sellers, UUID id) {
        var p = sellers.get(id);
        if (p == null) {
            return new SellerSummary(id.toString(), "—", "", "", 0, 0, false);
        }
        return new SellerSummary(id.toString(), p.getName(), p.getCity(), p.getNip(), p.getScore(), p.getOrdersCount(),
                p.isVerified());
    }

    private static BigDecimal lowestPrice(MasterProduct m) {
        return m.offers().stream().filter(o -> "ACTIVE".equals(o.status()))
                .map(o -> new BigDecimal(o.tiers().getLast().unitPrice())).min(Comparator.naturalOrder()).orElse(null);
    }
}
