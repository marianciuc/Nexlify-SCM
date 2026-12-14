package com.marianciuc.nexifly.inventory.moderation;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.inventory.catalog.Category;
import com.marianciuc.nexifly.inventory.catalog.CategoryTree;
import com.marianciuc.nexifly.inventory.catalog.MasterProduct;
import com.marianciuc.nexifly.inventory.catalog.MasterProductRepository;
import com.marianciuc.nexifly.inventory.catalog.MasterProductStatus;
import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.catalog.OfferRepository;
import com.marianciuc.nexifly.inventory.catalog.OfferStatus;
import com.marianciuc.nexifly.inventory.catalog.SellerProfile;
import com.marianciuc.nexifly.inventory.catalog.SellerProfileRepository;
import com.marianciuc.nexifly.inventory.catalog.dto.SellerDtos;
import com.marianciuc.nexifly.inventory.common.JsonText;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;

/** Maps proposals to the seller shape ({@code catalog/seller-types.ts}) and the moderator shape ({@code platform/types.ts}). */
@Component
@Transactional(readOnly = true)
public class ProposalViews {

    private static final TypeReference<SellerDtos.NewProductDraft> DRAFT = new TypeReference<>() {
    };

    private final MasterProductRepository products;
    private final OfferRepository offers;
    private final SellerProfileRepository sellers;
    private final CategoryTree categoryTree;
    private final MasterMerger merger;
    private final NamedParameterJdbcTemplate jdbc;

    public ProposalViews(MasterProductRepository products, OfferRepository offers, SellerProfileRepository sellers,
                         CategoryTree categoryTree, MasterMerger merger, NamedParameterJdbcTemplate jdbc) {
        this.products = products;
        this.offers = offers;
        this.sellers = sellers;
        this.categoryTree = categoryTree;
        this.merger = merger;
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ seller

    public List<ModerationDtos.SellerProposal> seller(List<ProductProposal> list) {
        Set<UUID> ids = new HashSet<>();
        list.forEach(p -> {
            if (p.getMasterProductId() != null) {
                ids.add(p.getMasterProductId());
            }
            if (p.getResultingMasterId() != null) {
                ids.add(p.getResultingMasterId());
            }
        });
        Map<UUID, MasterProduct> masters = byId(products.findAllById(ids));
        return list.stream().map(p -> {
            MasterProduct own = p.getMasterProductId() == null ? null : masters.get(p.getMasterProductId());
            MasterProduct result = p.getResultingMasterId() == null ? null : masters.get(p.getResultingMasterId());
            String expires = ProposalStatus.PROVISIONAL_CREATED.name().equals(p.getStatus()) && own != null
                    && own.getProvisionalUntil() != null ? own.getProvisionalUntil().toString() : null;
            String linked = ProposalStatus.LINKED.name().equals(p.getStatus())
                    ? (result != null ? result.getName() : p.getName()) : null;
            String reject = ProposalStatus.REJECTED.name().equals(p.getStatus())
                    ? (p.getRejectComment() != null && !p.getRejectComment().isBlank() ? p.getRejectComment()
                    : p.getRejectReason()) : null;
            return new ModerationDtos.SellerProposal(p.getId().toString(), p.getName(), nz(p.getGtin()),
                    p.getStatus(), p.getSubmittedAt().toString(), expires, linked, reject, draft(p), p.history());
        }).toList();
    }

    private static SellerDtos.NewProductDraft draft(ProductProposal p) {
        if (p.getPayload() == null || p.getPayload().isBlank()) {
            return null;
        }
        try {
            return JsonText.read(p.getPayload(), DRAFT, null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ moderator

    public ModerationDtos.AdminProposal admin(ProductProposal p) {
        return admin(List.of(p)).getFirst();
    }

    public List<ModerationDtos.AdminProposal> admin(List<ProductProposal> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<String, Category> cats = categoryTree.all();
        Set<UUID> ids = new HashSet<>();
        for (ProductProposal p : list) {
            if (p.getMasterProductId() != null) {
                ids.add(p.getMasterProductId());
            }
            if (p.getResultingMasterId() != null) {
                ids.add(p.getResultingMasterId());
            }
            p.candidates().forEach(c -> ids.add(UUID.fromString(c.productId())));
        }
        Map<UUID, MasterProduct> masters = byId(products.findAllById(ids));
        Set<UUID> current = list.stream().map(ProposalViews::currentMaster).filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());
        Map<UUID, Long> activeOffers = offers.findByMasterProductIdIn(current).stream()
                .filter(o -> o.getStatus() == OfferStatus.ACTIVE)
                .collect(Collectors.groupingBy(Offer::getMasterProductId, Collectors.counting()));
        Map<UUID, long[]> orders = orderStats(current);
        Map<UUID, SellerProfile> profiles = byKey(sellers.findAllById(list.stream()
                .map(ProductProposal::getProposerCompanyId).collect(Collectors.toSet())), SellerProfile::getCompanyId);

        List<ModerationDtos.AdminProposal> result = new ArrayList<>(list.size());
        for (ProductProposal p : list) {
            UUID masterId = currentMaster(p);
            MasterProduct mp = masterId == null ? null : masters.get(masterId);
            SellerProfile seller = profiles.get(p.getProposerCompanyId());
            boolean provisional = ProposalStatus.PROVISIONAL_CREATED.name().equals(p.getStatus());
            long[] stats = masterId == null ? new long[] {0, 0} : orders.getOrDefault(masterId, new long[] {0, 0});
            int active = masterId == null ? 0 : activeOffers.getOrDefault(masterId, 0L).intValue();
            String categoryId = mp != null ? mp.getCategoryId() : p.getCategoryId();
            ModerationDtos.ProposalAttributes attrs = new ModerationDtos.ProposalAttributes(
                    mp != null && mp.getVolumeL() != null ? ProposalSubmitService.plain(mp.getVolumeL()) : p.getVolumeL(),
                    p.getPh(), p.getWeightKg());
            List<ModerationDtos.ProposalCandidate> candidates = new ArrayList<>();
            for (ProductProposal.Candidate c : p.candidates()) {
                MasterProduct cm = masters.get(UUID.fromString(c.productId()));
                if (cm == null || cm.getId().equals(p.getMasterProductId())) {
                    continue;
                }
                boolean cycle = p.getMasterProductId() != null && cm.getStatus() == MasterProductStatus.MERGED
                        && merger.chainReaches(cm.getId(), p.getMasterProductId());
                candidates.add(new ModerationDtos.ProposalCandidate(cm.getId().toString(), cm.getName(),
                        nz(cm.getGtin()), c.similarity(), masterAttributes(cm), cycle ? Boolean.TRUE : null));
            }
            result.add(new ModerationDtos.AdminProposal(p.getId().toString(), p.getName(), nz(p.getGtin()),
                    seller == null ? "—" : seller.getName(), seller == null ? 0 : seller.getScore(), p.getStatus(),
                    p.getMatchScore().doubleValue(), provisional ? (int) stats[0] : null, active, (int) stats[1],
                    provisional ? p.getSubmittedAt().toString() : null, p.getSubmittedAt().toString(),
                    p.getSlaDueAt().toString(), p.getBrand(), nz(categoryId),
                    categoryId == null ? List.of() : CategoryTree.path(cats, categoryId), p.getUnit(),
                    p.getPalletQty(), p.isSdsAttached(), attrs, candidates, p.photos(), resolution(p)));
        }
        return result;
    }

    private static UUID currentMaster(ProductProposal p) {
        return p.getResultingMasterId() != null ? p.getResultingMasterId() : p.getMasterProductId();
    }

    private static ModerationDtos.Resolution resolution(ProductProposal p) {
        if (p.getDecidedAt() == null || p.isOpen()) {
            return null;
        }
        boolean linked = ProposalStatus.LINKED.name().equals(p.getStatus());
        boolean rejected = ProposalStatus.REJECTED.name().equals(p.getStatus());
        return new ModerationDtos.Resolution(p.getDecidedAt().toString(),
                linked && p.getResultingMasterId() != null ? p.getResultingMasterId().toString() : null,
                rejected ? p.getRejectReason() : null,
                rejected ? (p.getRejectComment() == null ? "" : p.getRejectComment()) : null);
    }

    static ModerationDtos.ProposalAttributes masterAttributes(MasterProduct mp) {
        BigDecimal volume = mp.getVolumeL() != null ? mp.getVolumeL()
                : Similarity.capacityLitres(mp.attributes().get("capacity"));
        BigDecimal ph = Similarity.decimalOrNull(mp.attributes().get("ph"));
        BigDecimal weight = mp.getWeightKg() == null || mp.getWeightKg().signum() == 0 ? null : mp.getWeightKg();
        return new ModerationDtos.ProposalAttributes(ProposalSubmitService.plain(volume),
                ProposalSubmitService.plain(ph), ProposalSubmitService.plain(weight));
    }

    /** masterId → [orders placed (not released/expired), orders in progress (ACTIVE/CONFIRMED reservations)]. */
    private Map<UUID, long[]> orderStats(Collection<UUID> masterIds) {
        Map<UUID, long[]> result = new HashMap<>();
        if (masterIds.isEmpty()) {
            return result;
        }
        jdbc.query("""
                SELECT o.master_product_id AS mp,
                       count(DISTINCT r.order_id) FILTER (WHERE r.status NOT IN ('RELEASED','EXPIRED')) AS placed,
                       count(DISTINCT r.order_id) FILTER (WHERE r.status IN ('ACTIVE','CONFIRMED')) AS open
                FROM reservation_lines l
                JOIN reservations r ON r.id = l.reservation_id
                JOIN offers o ON o.id = l.offer_id
                WHERE o.master_product_id IN (:ids)
                GROUP BY o.master_product_id
                """, Map.of("ids", masterIds), rs -> {
            result.put(rs.getObject("mp", UUID.class), new long[] {rs.getLong("placed"), rs.getLong("open")});
        });
        return result;
    }

    private static Map<UUID, MasterProduct> byId(List<MasterProduct> list) {
        return byKey(list, MasterProduct::getId);
    }

    private static <K, V> Map<K, V> byKey(List<V> list, Function<V, K> key) {
        return list.stream().collect(Collectors.toMap(key, Function.identity(), (a, b) -> a));
    }

    static String nz(String value) {
        return value == null ? "" : value;
    }
}
