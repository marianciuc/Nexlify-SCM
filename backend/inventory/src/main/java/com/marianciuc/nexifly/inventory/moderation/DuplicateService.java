package com.marianciuc.nexifly.inventory.moderation;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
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
import com.marianciuc.nexifly.inventory.catalog.SellerProfile;
import com.marianciuc.nexifly.inventory.catalog.SellerProfileRepository;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.Ids;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Duplicate candidates among live master products (SCR-703/704, vault 33 §4.4): list, merge B into A with attribute
 * choices, dismiss ("Różne"), and the nightly scan that proposes new pairs (score ≥ 0.70 within a top category).
 */
@Service
public class DuplicateService {

    private static final Logger log = LoggerFactory.getLogger(DuplicateService.class);
    private static final Set<String> CHOICE_KEYS = Set.of("name", "gtin", "brand", "capacity", "category", "photos");

    private final DuplicatePairRepository pairs;
    private final MasterProductRepository products;
    private final MasterProductHistoryRepository history;
    private final OfferRepository offers;
    private final SellerProfileRepository sellers;
    private final CategoryTree categoryTree;
    private final MatchingEngine matching;
    private final MasterMerger merger;
    private final ModerationEvents events;
    private final EntityManager em;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public DuplicateService(DuplicatePairRepository pairs, MasterProductRepository products,
                            MasterProductHistoryRepository history, OfferRepository offers,
                            SellerProfileRepository sellers, CategoryTree categoryTree, MatchingEngine matching,
                            MasterMerger merger, ModerationEvents events, EntityManager em, JdbcTemplate jdbc,
                            Clock clock) {
        this.pairs = pairs;
        this.products = products;
        this.history = history;
        this.offers = offers;
        this.sellers = sellers;
        this.categoryTree = categoryTree;
        this.matching = matching;
        this.merger = merger;
        this.events = events;
        this.em = em;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<ModerationDtos.DuplicatePairView> list() {
        List<DuplicatePair> all = pairs.findAllByOrderByDetectedAtDesc();
        Map<UUID, MasterProduct> masters = masters(all);
        List<DuplicatePair> visible = all.stream().filter(p -> !"PENDING".equals(p.getStatus())
                || (live(masters.get(p.getProductAId())) && live(masters.get(p.getProductBId())))).toList();
        return views(visible, masters);
    }

    @Transactional(readOnly = true)
    public ModerationDtos.DuplicatePairView get(String id) {
        DuplicatePair pair = pairs.findById(Ids.uuid(id)).orElseThrow(() -> new NotFoundException("Duplicate pair not found"));
        return views(List.of(pair), masters(List.of(pair))).getFirst();
    }

    @Transactional
    public ModerationDtos.DuplicatePairView merge(String id, ModerationDtos.MergeRequest req) {
        Instant now = clock.instant();
        String actor = Caller.actor();
        DuplicatePair pair = lockPending(Ids.uuid(id));
        Map<String, String> choices = req == null || req.choices() == null ? Map.of() : req.choices();
        for (Map.Entry<String, String> c : choices.entrySet()) {
            if (!CHOICE_KEYS.contains(c.getKey()) || !("A".equals(c.getValue()) || "B".equals(c.getValue()))) {
                throw new ValidationException("MERGE_CHOICE_INVALID", "choices: name|gtin|brand|capacity|category|photos → A|B");
            }
        }
        if (merger.chainReaches(pair.getProductAId(), pair.getProductBId())) {
            throw new ValidationException("MERGE_CYCLE", "Product A is already merged into product B");
        }
        MasterProduct[] locked = merger.lockPair(pair.getProductAId(), pair.getProductBId());
        MasterProduct a = locked[0];
        MasterProduct b = locked[1];
        String bName = b.getName();
        String bGtin = b.getGtin();
        String bBrand = b.getBrand();
        BigDecimal bVolume = b.getVolumeL();
        String bCapacity = b.attributes().get("capacity");
        String bCategory = b.getCategoryId();
        int bPhotos = b.getPhotos();

        merger.merge(b, a, actor, now);

        boolean edited = false;
        if ("B".equals(choices.get("name")) && !bName.equals(a.getName())) {
            a.rename(bName);
            edited = true;
        }
        if ("B".equals(choices.get("gtin")) && bGtin != null && !bGtin.equals(a.getGtin())) {
            a.setGtin(bGtin);
            edited = true;
        }
        if ("B".equals(choices.get("brand")) && !bBrand.equals(a.getBrand())) {
            a.setBrand(bBrand);
            edited = true;
        }
        if ("B".equals(choices.get("capacity"))) {
            Map<String, String> attrs = a.attributes();
            if (bCapacity == null) {
                attrs.remove("capacity");
            } else {
                attrs.put("capacity", bCapacity);
            }
            a.attributes(attrs);
            a.setVolumeL(bVolume != null ? bVolume : Similarity.capacityLitres(bCapacity));
            edited = true;
        }
        if ("B".equals(choices.get("category")) && !bCategory.equals(a.getCategoryId())) {
            a.setCategoryId(bCategory);
            history.save(new MasterProductHistory(a.getId(), "CATEGORY",
                    CategoryTree.label(categoryTree.all(), bCategory), now, actor));
        }
        a.setPhotos(a.getPhotos() + bPhotos);
        a.setUpdatedAt(now);
        if (edited) {
            history.save(new MasterProductHistory(a.getId(), "EDITED", null, now, actor));
        }
        events.masterUpserted(a);
        pair.setStatus("MERGED");
        pair.setDecidedAt(now);
        pair.setDecidedBy(actor);
        em.flush();
        return views(List.of(pair), masters(List.of(pair))).getFirst();
    }

    @Transactional
    public ModerationDtos.DuplicatePairView dismiss(String id) {
        DuplicatePair pair = lockPending(Ids.uuid(id));
        pair.setStatus("DIFFERENT");
        pair.setDecidedAt(clock.instant());
        pair.setDecidedBy(Caller.actor());
        return views(List.of(pair), masters(List.of(pair))).getFirst();
    }

    /**
     * Nightly duplicate scan (flow 47 §4): ACTIVE products of the same top category scored pairwise; new pairs with
     * score ≥ 0.70 are stored as PENDING (never re-proposing a decided pair). Single runner per cluster via ShedLock
     * {@code inventory-duplicate-scan} (ADR-019 (3)); the lock wraps the transaction and the scan is idempotent, so no
     * {@code lockAtLeastFor} is needed. Returns {@code null} when another instance holds the lock (ShedLock cannot
     * proxy a primitive return type).
     */
    @Scheduled(cron = "${inventory.moderation.duplicate-scan-cron:0 10 3 * * *}", zone = "Europe/Warsaw")
    @SchedulerLock(name = "inventory-duplicate-scan", lockAtMostFor = "PT30M")
    @Transactional
    public Integer scan() {
        Instant now = clock.instant();
        Map<String, Category> cats = categoryTree.all();
        Map<String, String> aliases = matching.aliasMap();
        List<MasterProduct> active = products.findByStatusIn(List.of(MasterProductStatus.ACTIVE)).stream()
                .sorted(Comparator.comparing(MasterProduct::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        int created = 0;
        for (int i = 0; i < active.size(); i++) {
            MasterProduct a = active.get(i);
            for (int j = i + 1; j < active.size(); j++) {
                MasterProduct b = active.get(j);
                if (!CategoryTree.topId(cats, a.getCategoryId()).equals(CategoryTree.topId(cats, b.getCategoryId()))) {
                    continue;
                }
                double score = Similarity.score(matching.features(a, cats), matching.features(b, cats), aliases);
                if (score < Similarity.PAIR || pairs.existsPair(a.getId(), b.getId())) {
                    continue;
                }
                DuplicatePair pair = new DuplicatePair();
                pair.setId(UUID.randomUUID());
                pair.setProductAId(a.getId());
                pair.setProductBId(b.getId());
                pair.setScore(BigDecimal.valueOf(score));
                pair.setStatus("PENDING");
                pair.setCategoryId(CategoryTree.topId(cats, a.getCategoryId()));
                pair.setDetectedAt(now);
                em.persist(pair);
                created++;
            }
        }
        if (created > 0) {
            log.info("Duplicate scan proposed {} new pair(s)", created);
        }
        return created;
    }

    // ------------------------------------------------------------------ helpers

    private DuplicatePair lockPending(UUID id) {
        DuplicatePair pair = em.find(DuplicatePair.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (pair == null) {
            throw new NotFoundException("Duplicate pair not found");
        }
        if (!"PENDING".equals(pair.getStatus())) {
            throw new ConflictException("PAIR_ALREADY_DECIDED", "Pair already decided: " + pair.getStatus());
        }
        return pair;
    }

    private static boolean live(MasterProduct mp) {
        return mp != null && MatchingEngine.LIVE.contains(mp.getStatus());
    }

    private Map<UUID, MasterProduct> masters(List<DuplicatePair> list) {
        Set<UUID> ids = new HashSet<>();
        list.forEach(p -> {
            ids.add(p.getProductAId());
            ids.add(p.getProductBId());
        });
        return products.findAllById(ids).stream().collect(Collectors.toMap(MasterProduct::getId, Function.identity()));
    }

    private List<ModerationDtos.DuplicatePairView> views(List<DuplicatePair> list, Map<UUID, MasterProduct> masters) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<String, Category> cats = categoryTree.all();
        Map<UUID, List<Offer>> byMaster = offers.findByMasterProductIdIn(masters.keySet()).stream()
                .filter(o -> o.getStatus() != OfferStatus.ARCHIVED)
                .sorted(Comparator.comparing(Offer::getNetPrice))
                .collect(Collectors.groupingBy(Offer::getMasterProductId));
        Map<UUID, String> sellerNames = sellers.findAll().stream()
                .collect(Collectors.toMap(SellerProfile::getCompanyId, SellerProfile::getName));
        List<ModerationDtos.DuplicatePairView> result = new ArrayList<>();
        for (DuplicatePair p : list) {
            MasterProduct a = masters.get(p.getProductAId());
            MasterProduct b = masters.get(p.getProductBId());
            if (a == null || b == null) {
                continue;
            }
            result.add(new ModerationDtos.DuplicatePairView(p.getId().toString(), p.getScore().doubleValue(),
                    p.getStatus(), p.getCategoryId(), p.getDetectedAt().toString(),
                    card(a, cats, byMaster, sellerNames), card(b, cats, byMaster, sellerNames)));
        }
        return result;
    }

    private static ModerationDtos.DuplicateCard card(MasterProduct mp, Map<String, Category> cats,
                                                     Map<UUID, List<Offer>> byMaster, Map<UUID, String> sellerNames) {
        String capacity = mp.attributes().get("capacity");
        BigDecimal litres = mp.getVolumeL() != null ? mp.getVolumeL() : Similarity.capacityLitres(capacity);
        if (capacity == null && litres != null) {
            capacity = ProposalSubmitService.plain(litres).replace('.', ',') + " l";
        }
        Integer ml = litres == null ? null : litres.multiply(BigDecimal.valueOf(1000)).intValue();
        List<ModerationDtos.CatalogOfferSummary> offerViews = byMaster.getOrDefault(mp.getId(), List.of()).stream()
                .map(o -> new ModerationDtos.CatalogOfferSummary(o.getId().toString(),
                        sellerNames.getOrDefault(o.getSellerCompanyId(), "—"), Dec.money(o.getNetPrice()), o.getMoq()))
                .toList();
        return new ModerationDtos.DuplicateCard(mp.getId().toString(), mp.getName(), ProposalViews.nz(mp.getGtin()),
                mp.getBrand(), capacity, ml, CategoryTree.label(cats, mp.getCategoryId()), mp.getPhotos(), offerViews,
                mp.getWatchers());
    }
}
