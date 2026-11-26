package com.marianciuc.nexifly.inventory.moderation;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.inventory.catalog.Category;
import com.marianciuc.nexifly.inventory.catalog.CategoryTree;
import com.marianciuc.nexifly.inventory.catalog.MasterProduct;
import com.marianciuc.nexifly.inventory.catalog.MasterProductRepository;
import com.marianciuc.nexifly.inventory.catalog.MasterProductStatus;
import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.catalog.OfferRepository;
import com.marianciuc.nexifly.inventory.catalog.OfferStatus;
import com.marianciuc.nexifly.inventory.catalog.dto.SellerDtos;
import com.marianciuc.nexifly.inventory.common.Dec;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Candidate search and scoring over live master products (vault 33 §4). The catalog is small: scored in memory. */
@Component
@Transactional(readOnly = true)
public class MatchingEngine {

    /** Statuses a new offer / proposal can be matched against. */
    public static final List<MasterProductStatus> MATCHABLE = List.of(MasterProductStatus.ACTIVE,
            MasterProductStatus.PROVISIONAL);
    /** Statuses holding a GTIN (unique index {@code ux_master_products_gtin_live}). */
    public static final List<MasterProductStatus> LIVE = List.of(MasterProductStatus.ACTIVE,
            MasterProductStatus.PROVISIONAL, MasterProductStatus.DISCONTINUED);

    private static final double MIN_CANDIDATE = 0.5;

    private final MasterProductRepository products;
    private final OfferRepository offers;
    private final CategoryTree categoryTree;
    private final BrandAliasRepository aliases;

    public MatchingEngine(MasterProductRepository products, OfferRepository offers, CategoryTree categoryTree,
                          BrandAliasRepository aliases) {
        this.products = products;
        this.offers = offers;
        this.categoryTree = categoryTree;
        this.aliases = aliases;
    }

    /** Normalised alias phrase → normalised canonical brand. */
    public Map<String, String> aliasMap() {
        Map<String, String> map = new HashMap<>();
        for (BrandAlias a : aliases.findAll()) {
            map.put(Similarity.normalizeToken(a.getAlias()), Similarity.normalizeToken(a.getBrand()));
        }
        return map;
    }

    public Similarity.Features features(MasterProduct mp, Map<String, Category> cats) {
        BigDecimal capacity = mp.getVolumeL() != null ? mp.getVolumeL()
                : Similarity.capacityLitres(mp.attributes().get("capacity"));
        return new Similarity.Features(mp.getName(), mp.getBrand(), CategoryTree.pathIds(cats, mp.getCategoryId()),
                capacity, Similarity.decimalOrNull(mp.attributes().get("ph")));
    }

    /** Scored candidates (≥ 0.5) best first, at most {@code limit}; {@code exclude} is skipped. */
    public List<ProductProposal.Candidate> candidates(Similarity.Features query, UUID exclude, int limit) {
        Map<String, Category> cats = categoryTree.all();
        Map<String, String> aliasMap = aliasMap();
        List<ProductProposal.Candidate> result = new ArrayList<>();
        for (MasterProduct mp : products.findByStatusIn(MATCHABLE)) {
            if (mp.getId().equals(exclude)) {
                continue;
            }
            double score = Similarity.score(query, features(mp, cats), aliasMap);
            if (score >= MIN_CANDIDATE) {
                result.add(new ProductProposal.Candidate(mp.getId().toString(), score));
            }
        }
        result.sort(Comparator.comparingDouble(ProductProposal.Candidate::similarity).reversed());
        return result.size() > limit ? List.copyOf(result.subList(0, limit)) : result;
    }

    /** SCR-206: exact GTIN match + name-similar products (≥ 0.5, top 5). */
    public SellerDtos.CatalogSearchResult search(String gtinRaw, String q) {
        String gtin = Gtin.normalize(gtinRaw);
        String name = q == null ? "" : q.trim();
        List<MasterProduct> live = products.findByStatusIn(MATCHABLE);
        MasterProduct exact = gtin.isEmpty() ? null
                : live.stream().filter(p -> gtin.equals(p.getGtin())).findFirst().orElse(null);
        Map<String, String> aliasMap = aliasMap();
        List<Map.Entry<MasterProduct, Double>> scored = new ArrayList<>();
        if (!name.isEmpty()) {
            for (MasterProduct mp : live) {
                if (exact != null && mp.getId().equals(exact.getId())) {
                    continue;
                }
                double score = Similarity.nameScore(name, mp.getName() + " " + mp.getBrand(), aliasMap);
                double plain = Similarity.nameScore(name, mp.getName(), aliasMap);
                score = Math.max(score, plain);
                if (score >= MIN_CANDIDATE) {
                    scored.add(Map.entry(mp, score));
                }
            }
        }
        scored.sort(Map.Entry.<MasterProduct, Double>comparingByValue().reversed());
        List<Map.Entry<MasterProduct, Double>> top = scored.size() > 5 ? scored.subList(0, 5) : scored;
        List<MasterProduct> toMap = new ArrayList<>();
        if (exact != null) {
            toMap.add(exact);
        }
        top.forEach(e -> toMap.add(e.getKey()));
        Map<UUID, SellerDtos.CatalogProduct> views = catalogProducts(toMap);
        SellerDtos.CatalogMatch exactMatch = exact == null ? null
                : new SellerDtos.CatalogMatch(views.get(exact.getId()), 1, true);
        List<SellerDtos.CatalogMatch> similar = top.stream()
                .map(e -> new SellerDtos.CatalogMatch(views.get(e.getKey().getId()), e.getValue(), false))
                .toList();
        return new SellerDtos.CatalogSearchResult(new SellerDtos.SearchQuery(gtin, name), exactMatch, similar);
    }

    /** {@code catalog/seller-types.ts:CatalogProduct} (sellers / "od" price over ACTIVE offers). */
    public Map<UUID, SellerDtos.CatalogProduct> catalogProducts(Collection<MasterProduct> masters) {
        Map<UUID, SellerDtos.CatalogProduct> result = new LinkedHashMap<>();
        if (masters.isEmpty()) {
            return result;
        }
        Map<String, Category> cats = categoryTree.all();
        Map<UUID, List<Offer>> byMaster = offers.findByMasterProductIdIn(
                        masters.stream().map(MasterProduct::getId).collect(Collectors.toSet())).stream()
                .filter(o -> o.getStatus() == OfferStatus.ACTIVE)
                .collect(Collectors.groupingBy(Offer::getMasterProductId));
        for (MasterProduct mp : masters) {
            List<Offer> active = byMaster.getOrDefault(mp.getId(), List.of());
            int sellers = (int) active.stream().map(Offer::getSellerCompanyId).distinct().count();
            BigDecimal from = active.stream().map(Offer::getNetPrice).min(Comparator.naturalOrder()).orElse(null);
            String status = mp.getStatus() == MasterProductStatus.PROVISIONAL ? "PROVISIONAL" : "ACTIVE";
            result.put(mp.getId(), new SellerDtos.CatalogProduct(mp.getId().toString(), mp.getName(), mp.getBrand(),
                    mp.getGtin() == null ? "" : mp.getGtin(), CategoryTree.label(cats, mp.getCategoryId()),
                    mp.getUnit(), mp.getPallet(), sellers, Dec.money(from), status, mp.isVerified(),
                    mp.attributes()));
        }
        return result;
    }
}
