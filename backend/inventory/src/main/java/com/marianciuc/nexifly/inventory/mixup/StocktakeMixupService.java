package com.marianciuc.nexifly.inventory.mixup;

import java.math.BigDecimal;
import java.math.RoundingMode;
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

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.documents.Stocktake;
import com.marianciuc.nexifly.inventory.documents.StocktakeCompensations;
import com.marianciuc.nexifly.inventory.documents.StocktakeLine;
import com.marianciuc.nexifly.inventory.documents.StocktakeLineRepository;
import com.marianciuc.nexifly.inventory.documents.StocktakeRepository;
import com.marianciuc.nexifly.inventory.mixup.MixupDtos.HintView;
import com.marianciuc.nexifly.inventory.mixup.ProductSimilarity.ProductFacts;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Mix-up hints of a stocktake: the net shortage of a product paired with the net surplus of a similar product of
 * comparable quantity. Hints are suggestions only; nothing is posted until the stocktake is, and then only the pairs the
 * user accepted (through {@link StocktakeCompensations}).
 *
 * <p>Cost: only the stocktake's own differences are loaded and paired. Surplus products are sorted by quantity, so a
 * shortage is compared only with the surplus products inside its quantity window (ratio ≥ 0.5, i.e. [q/2, 2q]); the text
 * features are prepared once per product. A stocktake with S shortage and U surplus products costs O(S·log U + pairs
 * inside the windows) score evaluations, never a pass over the company's catalogue.
 */
@Service
public class StocktakeMixupService implements StocktakeCompensations {

    /** At most this many hints per shortage product and per surplus product (the best by score). */
    static final int PER_PRODUCT = 3;

    private final MixupHintRepository hints;
    private final StocktakeRepository stocktakes;
    private final StocktakeLineRepository lines;
    private final NamedParameterJdbcTemplate jdbc;
    private final ProductSimilarity similarity;
    private final Clock clock;

    public StocktakeMixupService(MixupHintRepository hints, StocktakeRepository stocktakes,
                                 StocktakeLineRepository lines, NamedParameterJdbcTemplate jdbc,
                                 ProductSimilarity similarity, Clock clock) {
        this.hints = hints;
        this.stocktakes = stocktakes;
        this.lines = lines;
        this.jdbc = jdbc;
        this.similarity = similarity;
        this.clock = clock;
    }

    /** One product's net difference in the stocktake: first line gives the place and cost. */
    private record Net(UUID productId, int qty, String location, BigDecimal unitCost) {
    }

    private record Candidate(Net shortage, Net surplus, double score) {
    }

    // ------------------------------------------------------------------ stocktake hints

    /** Builds the pairs not yet known for the stocktake, refreshes the undecided ones and returns all of them. */
    @Transactional
    public List<HintView> forStocktake(String idOrNumber) {
        UUID company = Caller.companyId();
        UUID id = Ids.uuidOrNull(idOrNumber);
        if (id == null) {
            id = stocktakes.idByNumber(company, idOrNumber).orElseThrow(() -> new NotFoundException("Stocktake not found"));
        }
        Stocktake s = stocktakes.lockById(id).filter(x -> company.equals(x.getOwnerCompanyId()))
                .orElseThrow(() -> new NotFoundException("Stocktake not found"));
        List<MixupHint> existing = hints.findByStocktakeIdOrderByScoreDescCreatedAtAsc(s.getId());
        if (!"POSTED".equals(s.getStatus())) {
            existing = refresh(s, existing);
        }
        return views(existing);
    }

    private List<MixupHint> refresh(Stocktake s, List<MixupHint> existing) {
        List<StocktakeLine> counted = lines.findByStocktakeIdOrderByLineNo(s.getId()).stream()
                .filter(l -> l.getCounted() != null && l.diff() != 0 && l.getProductId() != null).toList();
        Map<UUID, Net> shortages = nets(counted, true);
        Map<UUID, Net> surpluses = nets(counted, false);
        List<Candidate> chosen = candidates(shortages, surpluses, facts(shortages, surpluses));
        Map<String, MixupHint> byPair = new HashMap<>();
        existing.forEach(h -> byPair.put(h.getShortageProductId() + ">" + h.getSurplusProductId(), h));
        Instant now = clock.instant();
        List<MixupHint> out = new ArrayList<>();
        Set<String> kept = new java.util.HashSet<>();
        for (Candidate c : chosen) {
            String key = c.shortage().productId() + ">" + c.surplus().productId();
            kept.add(key);
            MixupHint h = byPair.get(key);
            if (h == null) {
                h = new MixupHint();
                h.setId(UUID.randomUUID());
                h.setCompanyId(s.getOwnerCompanyId());
                h.setWarehouseId(s.getWarehouseId());
                h.setSource(MixupHint.STOCKTAKE);
                h.setStocktakeId(s.getId());
                h.setShortageProductId(c.shortage().productId());
                h.setSurplusProductId(c.surplus().productId());
                h.setCreatedAt(now);
            } else if (!MixupHint.NEW.equals(h.getStatus())) {
                out.add(h); // decided: stays as it was decided
                continue;
            }
            h.setShortageQty(c.shortage().qty());
            h.setSurplusQty(c.surplus().qty());
            h.setScore(BigDecimal.valueOf(c.score()).setScale(2, RoundingMode.HALF_UP));
            h.setValueDiff(c.surplus().unitCost().subtract(c.shortage().unitCost())
                    .multiply(BigDecimal.valueOf(c.shortage().qty())).setScale(2, RoundingMode.HALF_UP));
            out.add(hints.save(h));
        }
        for (MixupHint h : existing) {
            String key = h.getShortageProductId() + ">" + h.getSurplusProductId();
            if (kept.contains(key)) {
                continue;
            }
            if (MixupHint.NEW.equals(h.getStatus())) {
                hints.delete(h); // the counts changed: the pair no longer qualifies
            } else {
                out.add(h);
            }
        }
        hints.flush();
        out.sort(Comparator.comparing(MixupHint::getScore).reversed().thenComparing(MixupHint::getCreatedAt));
        return out;
    }

    private static Map<UUID, Net> nets(List<StocktakeLine> counted, boolean shortage) {
        Map<UUID, Integer> sum = new LinkedHashMap<>();
        Map<UUID, StocktakeLine> first = new HashMap<>();
        for (StocktakeLine l : counted) {
            sum.merge(l.getProductId(), l.diff(), Integer::sum);
            if ((l.diff() < 0) == shortage) {
                first.putIfAbsent(l.getProductId(), l);
            }
        }
        Map<UUID, Net> out = new LinkedHashMap<>();
        sum.forEach((product, net) -> {
            if (shortage ? net < 0 : net > 0) {
                StocktakeLine l = first.get(product);
                out.put(product, new Net(product, Math.abs(net), l.getLocation(),
                        l.getUnitCost() == null ? BigDecimal.ZERO : l.getUnitCost()));
            }
        });
        return out;
    }

    private Map<UUID, ProductFacts> facts(Map<UUID, Net> shortages, Map<UUID, Net> surpluses) {
        Map<UUID, Net> all = new HashMap<>(shortages);
        all.putAll(surpluses);
        Map<UUID, ProductFacts> out = new HashMap<>();
        if (all.isEmpty()) {
            return out;
        }
        jdbc.query("SELECT id, name, group_name, brand, gtin FROM products WHERE id IN (:ids)",
                new MapSqlParameterSource("ids", all.keySet()), rs -> {
                    UUID id = rs.getObject("id", UUID.class);
                    Net n = all.get(id);
                    out.put(id, new ProductFacts(id, rs.getString("name"), rs.getString("group_name"),
                            rs.getString("brand"), rs.getString("gtin"), n.location(), n.unitCost()));
                });
        return out;
    }

    private List<Candidate> candidates(Map<UUID, Net> shortages, Map<UUID, Net> surpluses,
                                       Map<UUID, ProductFacts> facts) {
        Map<UUID, ProductSimilarity.Prepared> prepared = new HashMap<>();
        facts.forEach((id, f) -> prepared.put(id, similarity.prepare(f)));
        List<Net> bySurplusQty = surpluses.values().stream().filter(n -> prepared.containsKey(n.productId()))
                .sorted(Comparator.comparingInt(Net::qty)).toList();
        List<Candidate> all = new ArrayList<>();
        for (Net x : shortages.values()) {
            if (!prepared.containsKey(x.productId())) {
                continue;
            }
            // the window of comparable surplus quantities; candidates are re-checked by the exact ratio
            int from = firstAtLeast(bySurplusQty, (int) Math.floor(x.qty() / 2.0));
            for (int i = from; i < bySurplusQty.size() && bySurplusQty.get(i).qty() <= 2L * x.qty(); i++) {
                Net y = bySurplusQty.get(i);
                if (y.productId().equals(x.productId()) || !similarity.quantityComparable(x.qty(), y.qty())) {
                    continue;
                }
                double score = similarity.score(prepared.get(x.productId()), prepared.get(y.productId()));
                if (score >= similarity.threshold() - 1e-9) {
                    all.add(new Candidate(x, y, score));
                }
            }
        }
        all.sort(Comparator.comparingDouble(Candidate::score).reversed()
                .thenComparing(c -> c.shortage().productId()).thenComparing(c -> c.surplus().productId()));
        Map<UUID, Integer> perShortage = new HashMap<>();
        Map<UUID, Integer> perSurplus = new HashMap<>();
        List<Candidate> chosen = new ArrayList<>();
        for (Candidate c : all) {
            if (perShortage.getOrDefault(c.shortage().productId(), 0) >= PER_PRODUCT
                    || perSurplus.getOrDefault(c.surplus().productId(), 0) >= PER_PRODUCT) {
                continue;
            }
            perShortage.merge(c.shortage().productId(), 1, Integer::sum);
            perSurplus.merge(c.surplus().productId(), 1, Integer::sum);
            chosen.add(c);
        }
        return chosen;
    }

    private static int firstAtLeast(List<Net> sorted, int qty) {
        int lo = 0;
        int hi = sorted.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (sorted.get(mid).qty() < qty) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    // ------------------------------------------------------------------ list and decisions

    @Transactional(readOnly = true)
    public List<HintView> list(String status, UUID warehouseId) {
        if (status != null && !Set.of(MixupHint.NEW, MixupHint.ACCEPTED, MixupHint.DISMISSED).contains(status)) {
            throw new BadRequestException("status must be NEW, ACCEPTED or DISMISSED");
        }
        return views(hints.search(Caller.companyId(), status, warehouseId));
    }

    @Transactional
    public HintView accept(String id) {
        return decide(id, MixupHint.ACCEPTED);
    }

    @Transactional
    public HintView dismiss(String id) {
        return decide(id, MixupHint.DISMISSED);
    }

    private HintView decide(String rawId, String decision) {
        UUID company = Caller.companyId();
        UUID id = Ids.uuid(rawId);
        MixupHint probe = hints.findById(id).filter(h -> company.equals(h.getCompanyId()))
                .orElseThrow(() -> new NotFoundException("MIXUP_HINT_NOT_FOUND", "Hint not found"));
        // the stocktake row first (as posting does), then the hint: a decision cannot interleave with the posting
        Stocktake s = probe.getStocktakeId() == null ? null : stocktakes.lockById(probe.getStocktakeId()).orElse(null);
        MixupHint h = hints.lockById(id).orElseThrow(() -> new NotFoundException("MIXUP_HINT_NOT_FOUND", "Hint not found"));
        if (decision.equals(h.getStatus())) {
            return views(List.of(h)).getFirst();
        }
        if (!MixupHint.NEW.equals(h.getStatus()) || s != null && "POSTED".equals(s.getStatus())) {
            throw new ConflictException("MIXUP_HINT_CLOSED", "The hint is already decided or its stocktake is posted");
        }
        h.setStatus(decision);
        h.setDecidedBy(Caller.actor());
        h.setDecidedAt(clock.instant());
        return views(List.of(hints.save(h))).getFirst();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Compensation> acceptedFor(UUID stocktakeId) {
        return hints.findByStocktakeIdAndStatusOrderByDecidedAtAscIdAsc(stocktakeId, MixupHint.ACCEPTED).stream()
                .map(h -> new Compensation(h.getShortageProductId(), h.getSurplusProductId())).toList();
    }

    // ------------------------------------------------------------------ view

    private List<HintView> views(List<MixupHint> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<UUID, String> names = new HashMap<>();
        Set<UUID> ids = list.stream().flatMap(h -> java.util.stream.Stream.of(h.getShortageProductId(),
                h.getSurplusProductId())).collect(Collectors.toSet());
        jdbc.query("SELECT id, name FROM products WHERE id IN (:ids)", new MapSqlParameterSource("ids", ids),
                rs -> {
                    names.put(rs.getObject("id", UUID.class), rs.getString("name"));
                });
        return list.stream().map(h -> new HintView(h.getId().toString(), h.getSource(),
                h.getStocktakeId() == null ? null : h.getStocktakeId().toString(), h.getWarehouseId().toString(),
                h.getShortageProductId().toString(), names.getOrDefault(h.getShortageProductId(), ""),
                h.getSurplusProductId().toString(), names.getOrDefault(h.getSurplusProductId(), ""),
                h.getShortageQty(), h.getSurplusQty(), h.getScore().doubleValue(), Dec.money(h.getValueDiff()),
                h.getStatus(), h.getDecidedBy(), h.getDecidedAt() == null ? null : h.getDecidedAt().toString(),
                h.getCreatedAt().toString())).toList();
    }
}
