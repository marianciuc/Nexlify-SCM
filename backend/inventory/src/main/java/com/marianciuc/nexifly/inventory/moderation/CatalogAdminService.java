package com.marianciuc.nexifly.inventory.moderation;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.catalog.Category;
import com.marianciuc.nexifly.inventory.catalog.CategoryTree;
import com.marianciuc.nexifly.inventory.catalog.MasterProduct;
import com.marianciuc.nexifly.inventory.catalog.MasterProductHistory;
import com.marianciuc.nexifly.inventory.catalog.MasterProductHistoryRepository;
import com.marianciuc.nexifly.inventory.catalog.MasterProductRepository;
import com.marianciuc.nexifly.inventory.catalog.MasterProductStatus;
import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.catalog.OfferRepository;
import com.marianciuc.nexifly.inventory.catalog.OfferStatus;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Ids;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Category options, category attribute schema and master-product administration (SCR-705…707). */
@Service
public class CatalogAdminService {

    private static final Set<String> ATTRIBUTE_TYPES = Set.of("TEXT", "NUMBER", "NUMBER_UNIT", "LIST", "FILE",
            "BOOLEAN");

    private final CategoryTree categoryTree;
    private final CategoryAttributeRepository attributes;
    private final MasterProductRepository products;
    private final MasterProductHistoryRepository history;
    private final OfferRepository offers;
    private final BrandAliasRepository aliases;
    private final MasterMerger merger;
    private final ModerationEvents events;
    private final EntityManager em;
    private final Clock clock;

    public CatalogAdminService(CategoryTree categoryTree, CategoryAttributeRepository attributes,
                               MasterProductRepository products, MasterProductHistoryRepository history,
                               OfferRepository offers, BrandAliasRepository aliases, MasterMerger merger,
                               ModerationEvents events, EntityManager em, Clock clock) {
        this.categoryTree = categoryTree;
        this.attributes = attributes;
        this.products = products;
        this.history = history;
        this.offers = offers;
        this.aliases = aliases;
        this.merger = merger;
        this.events = events;
        this.em = em;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ categories

    @Transactional(readOnly = true)
    public List<ModerationDtos.CatalogCategoryOption> leaves() {
        Map<String, Category> cats = categoryTree.all();
        return CategoryTree.leaves(cats).stream()
                .map(c -> new ModerationDtos.CatalogCategoryOption(c.getId(), CategoryTree.path(cats, c.getId())))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ModerationDtos.CatalogAdminCategory> categories() {
        Map<String, Category> cats = categoryTree.all();
        Map<String, Long> own = attributes.findAll().stream()
                .collect(Collectors.groupingBy(CategoryAttribute::getCategoryId, Collectors.counting()));
        Map<String, Long> productsBy = new HashMap<>();
        for (MasterProduct mp : products.findByStatusIn(MatchingEngine.LIVE)) {
            for (String id : CategoryTree.pathIds(cats, mp.getCategoryId())) {
                productsBy.merge(id, 1L, Long::sum);
            }
        }
        return cats.values().stream()
                .sorted(Comparator.comparing((Category c) -> CategoryTree.label(cats, c.getId())))
                .map(c -> {
                    List<String> path = CategoryTree.pathIds(cats, c.getId());
                    int inherited = path.subList(0, Math.max(0, path.size() - 1)).stream()
                            .mapToInt(id -> own.getOrDefault(id, 0L).intValue()).sum();
                    return new ModerationDtos.CatalogAdminCategory(c.getId(), CategoryTree.label(cats, c.getId()),
                            inherited, productsBy.getOrDefault(c.getId(), 0L));
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public Map<String, Long> attributeCounts() {
        return attributes.findAll().stream()
                .collect(Collectors.groupingBy(CategoryAttribute::getCategoryId, LinkedHashMap::new,
                        Collectors.counting()));
    }

    @Transactional(readOnly = true)
    public List<ModerationDtos.CategoryAttributeView> attributes(String categoryId) {
        requireCategory(categoryId);
        return attributes.findByCategoryIdOrderBySortOrderAscCreatedAtAsc(categoryId).stream()
                .map(CatalogAdminService::view).toList();
    }

    @Transactional
    public ModerationDtos.CategoryAttributeView createAttribute(String categoryId,
                                                                ModerationDtos.SaveCategoryAttributeRequest req) {
        requireCategory(categoryId);
        validate(req);
        List<CategoryAttribute> existing = attributes.findByCategoryIdOrderBySortOrderAscCreatedAtAsc(categoryId);
        ensureUnique(existing, req.name(), null);
        Instant now = clock.instant();
        CategoryAttribute a = new CategoryAttribute();
        a.setId(UUID.randomUUID());
        a.setCategoryId(categoryId);
        a.setSortOrder(existing.stream().mapToInt(CategoryAttribute::getSortOrder).max().orElse(0) + 1);
        a.setCreatedAt(now);
        apply(a, req, now);
        em.persist(a);
        return view(a);
    }

    @Transactional
    public ModerationDtos.CategoryAttributeView updateAttribute(String categoryId, String attributeId,
                                                                ModerationDtos.SaveCategoryAttributeRequest req) {
        requireCategory(categoryId);
        CategoryAttribute a = attributes.findById(Ids.uuid(attributeId))
                .filter(x -> x.getCategoryId().equals(categoryId))
                .orElseThrow(() -> new NotFoundException("Attribute not found"));
        validate(req);
        ensureUnique(attributes.findByCategoryIdOrderBySortOrderAscCreatedAtAsc(categoryId), req.name(), a.getId());
        apply(a, req, clock.instant());
        return view(a);
    }

    private void requireCategory(String categoryId) {
        if (categoryId == null || !categoryTree.all().containsKey(categoryId)) {
            throw new NotFoundException("Category not found");
        }
    }

    private static void validate(ModerationDtos.SaveCategoryAttributeRequest req) {
        if (req == null || req.name() == null || req.name().isBlank()) {
            throw new ValidationException("ATTRIBUTE_NAME_REQUIRED", "name is required");
        }
        if (req.name().trim().length() > 128) {
            throw new ValidationException("ATTRIBUTE_NAME_INVALID", "name is longer than 128 characters");
        }
        if (req.type() == null || !ATTRIBUTE_TYPES.contains(req.type())) {
            throw new ValidationException("ATTRIBUTE_TYPE_INVALID",
                    "type: TEXT | NUMBER | NUMBER_UNIT | LIST | FILE | BOOLEAN");
        }
        if ("LIST".equals(req.type()) && (req.values() == null || req.values().stream().allMatch(v -> v == null
                || v.isBlank()))) {
            throw new ValidationException("ATTRIBUTE_VALUES_REQUIRED", "LIST attributes need at least one value");
        }
    }

    private static void ensureUnique(List<CategoryAttribute> existing, String name, UUID self) {
        String n = name.trim();
        boolean clash = existing.stream().anyMatch(a -> !a.getId().equals(self) && a.getName().trim().equalsIgnoreCase(n));
        if (clash) {
            throw new ConflictException("ATTRIBUTE_EXISTS", "Attribute already exists: " + n);
        }
    }

    private static void apply(CategoryAttribute a, ModerationDtos.SaveCategoryAttributeRequest req, Instant now) {
        a.setName(req.name().trim());
        a.setType(req.type());
        a.setUnit(req.unit() == null || req.unit().isBlank() ? null : req.unit().trim());
        a.setRequired(Boolean.TRUE.equals(req.required()));
        a.setFilterable(req.filterable() == null || req.filterable());
        a.values("LIST".equals(req.type()) && req.values() != null
                ? req.values().stream().filter(v -> v != null && !v.isBlank()).map(String::trim).distinct().toList()
                : List.of());
        a.setUpdatedAt(now);
    }

    private static ModerationDtos.CategoryAttributeView view(CategoryAttribute a) {
        return new ModerationDtos.CategoryAttributeView(a.getId().toString(), a.getCategoryId(), a.getName(),
                a.getType(), a.getUnit(), a.isRequired(), a.isFilterable(), a.values());
    }

    // ------------------------------------------------------------------ master products (admin)

    @Transactional(readOnly = true)
    public List<ModerationDtos.MasterProductAdmin> products() {
        List<MasterProduct> all = products.findAll().stream()
                .sorted(Comparator.comparing(MasterProduct::getUpdatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
        return views(all);
    }

    @Transactional(readOnly = true)
    public ModerationDtos.MasterProductAdmin product(String id) {
        return views(List.of(find(id))).getFirst();
    }

    @Transactional
    public ModerationDtos.MasterProductAdmin update(String id, ModerationDtos.UpdateMasterProductRequest req) {
        Instant now = clock.instant();
        MasterProduct mp = merger.lock(Ids.uuid(id));
        if (mp.getStatus() == MasterProductStatus.MERGED || mp.getStatus() == MasterProductStatus.REJECTED) {
            throw new ConflictException("CATALOG_PRODUCT_IMMUTABLE", "Product is " + mp.getStatus());
        }
        if (req == null || req.name() == null || req.name().isBlank()) {
            throw new ValidationException("CATALOG_NAME_REQUIRED", "name is required");
        }
        if (req.volumeL() != null && req.volumeL() < 0) {
            throw new ValidationException("CATALOG_VOLUME_INVALID", "volumeL must not be negative");
        }
        mp.rename(req.name().trim());
        mp.setBrand(req.brand() == null ? "" : req.brand().trim());
        mp.setVolumeL(req.volumeL() == null ? null : BigDecimal.valueOf(req.volumeL()));
        Map<String, String> attrs = mp.attributes();
        if (req.volumeL() == null) {
            attrs.remove("capacity");
        } else {
            attrs.put("capacity", ProposalSubmitService.plain(BigDecimal.valueOf(req.volumeL())).replace('.', ',')
                    + " l");
        }
        mp.attributes(attrs);
        mp.setApplication(req.application() == null || req.application().isBlank() ? null : req.application().trim());
        mp.setUpdatedAt(now);
        history.save(new MasterProductHistory(mp.getId(), "EDITED", null, now, Caller.actor()));
        events.masterUpserted(mp);
        return views(List.of(mp)).getFirst();
    }

    /** DISCONTINUED; with live offers the card is "phasing out" until they run out (no new offers). */
    @Transactional
    public ModerationDtos.MasterProductAdmin discontinue(String id) {
        Instant now = clock.instant();
        MasterProduct mp = merger.lock(Ids.uuid(id));
        if (mp.getStatus() == MasterProductStatus.DISCONTINUED) {
            return views(List.of(mp)).getFirst();
        }
        if (mp.getStatus() != MasterProductStatus.ACTIVE && mp.getStatus() != MasterProductStatus.PROVISIONAL) {
            throw new ConflictException("CATALOG_INVALID_TRANSITION", "Cannot discontinue a " + mp.getStatus()
                    + " product");
        }
        boolean live = offers.findByMasterProductId(mp.getId()).stream()
                .anyMatch(o -> o.getStatus() == OfferStatus.ACTIVE || o.getStatus() == OfferStatus.PAUSED);
        mp.setStatus(MasterProductStatus.DISCONTINUED);
        mp.setPhasingOut(live);
        mp.setProvisionalUntil(null);
        mp.setUpdatedAt(now);
        history.save(new MasterProductHistory(mp.getId(), "DISCONTINUED", null, now, Caller.actor()));
        events.masterUpserted(mp);
        return views(List.of(mp)).getFirst();
    }

    private MasterProduct find(String id) {
        return products.findById(Ids.uuid(id)).orElseThrow(() -> new NotFoundException("Master product not found"));
    }

    private List<ModerationDtos.MasterProductAdmin> views(List<MasterProduct> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<String, Category> cats = categoryTree.all();
        Set<UUID> ids = list.stream().map(MasterProduct::getId).collect(Collectors.toSet());
        Map<UUID, Long> offerCounts = offers.findByMasterProductIdIn(ids).stream()
                .filter(o -> o.getStatus() != OfferStatus.ARCHIVED)
                .collect(Collectors.groupingBy(Offer::getMasterProductId, Collectors.counting()));
        Map<String, List<String>> synonyms = new LinkedHashMap<>();
        Map<String, String> canonicalByNorm = new HashMap<>();
        for (BrandAlias a : aliases.findAll().stream().sorted(Comparator.comparing(BrandAlias::getAlias)).toList()) {
            synonyms.computeIfAbsent(a.getBrand(), k -> new ArrayList<>()).add(a.getAlias());
            canonicalByNorm.put(Similarity.normalizeToken(a.getBrand()), a.getBrand());
        }
        Map<UUID, List<MasterProductHistory>> hist = new HashMap<>();
        if (list.size() == 1) {
            hist.put(list.getFirst().getId(), history.findByProductIdOrderByAtAsc(list.getFirst().getId()));
        } else {
            hist.putAll(history.findAll().stream().filter(h -> ids.contains(h.getProductId()))
                    .collect(Collectors.groupingBy(MasterProductHistory::getProductId)));
        }
        List<ModerationDtos.MasterProductAdmin> result = new ArrayList<>(list.size());
        for (MasterProduct mp : list) {
            List<ModerationDtos.BrandSynonyms> brandSynonyms = new ArrayList<>();
            Set<String> tokens = new java.util.HashSet<>(List.of(
                    Similarity.normalizeToken(mp.getName() + " " + mp.getBrand()).split(" ")));
            for (Map.Entry<String, List<String>> e : synonyms.entrySet()) {
                String norm = Similarity.normalizeToken(e.getKey());
                boolean matches = norm.equals(Similarity.normalizeToken(mp.getBrand()))
                        || (!norm.contains(" ") && tokens.contains(norm));
                if (matches && canonicalByNorm.containsKey(norm)) {
                    brandSynonyms.add(new ModerationDtos.BrandSynonyms(e.getKey(), List.copyOf(e.getValue())));
                }
            }
            List<ModerationDtos.ProductHistoryEntry> entries = hist.getOrDefault(mp.getId(), List.of()).stream()
                    .sorted(Comparator.comparing(MasterProductHistory::getAt).reversed())
                    .map(h -> new ModerationDtos.ProductHistoryEntry(h.getId().toString(), h.getKind(), h.getSubject(),
                            h.getAt().toString(), h.getActor()))
                    .toList();
            result.add(new ModerationDtos.MasterProductAdmin(mp.getId().toString(), mp.getName(),
                    ProposalViews.nz(mp.getGtin()), mp.getBrand(), mp.getCategoryId(),
                    CategoryTree.label(cats, mp.getCategoryId()),
                    mp.getVolumeL() == null ? null : mp.getVolumeL().doubleValue(), mp.getApplication(),
                    mp.getStatus().name(), mp.isPhasingOut(), offerCounts.getOrDefault(mp.getId(), 0L).intValue(),
                    mp.getUpdatedAt() == null ? null : mp.getUpdatedAt().toString(), brandSynonyms, entries));
        }
        return result;
    }
}
