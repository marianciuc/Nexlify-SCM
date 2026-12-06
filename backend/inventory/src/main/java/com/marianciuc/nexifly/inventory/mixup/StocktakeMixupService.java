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
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Chunks;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.documents.Stocktake;
import com.marianciuc.nexifly.inventory.documents.StocktakeCompensations;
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
    static final int DEFAULT_LIMIT = 200;
    static final int MAX_LIMIT = 1000;

    private final MixupHintRepository hints;
    private final StocktakeRepository stocktakes;
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;
    private final PairFinder finder;

    public StocktakeMixupService(MixupHintRepository hints, StocktakeRepository stocktakes,
                                 NamedParameterJdbcTemplate jdbc,
                                 ProductSimilarity similarity, MixupProperties props, Clock clock) {
        this.hints = hints;
        this.stocktakes = stocktakes;
        this.jdbc = jdbc;
        this.clock = clock;
        this.finder = new PairFinder(similarity, props);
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
        if (!"POSTED".equals(s.getStatus())) {
            refreshJdbc(s.getId());
        }
        return views(hints.findByStocktakeIdOrderByScoreDescCreatedAtAsc(s.getId()));
    }

    /** A counted difference of a stocktake line. */
    private record Diff(UUID productId, int diff, String location, BigDecimal unitCost) {
    }

    /**
     * Plain JDBC on purpose (no JPA entity, no transactional repository proxy): the posting runs it inside a savepoint
     * and must be able to roll it back without leaving rollback-only marks or half-flushed entities behind.
     */
    private void refreshJdbc(UUID stocktakeId) {
        MapSqlParameterSource byStocktake = new MapSqlParameterSource("s", stocktakeId);
        Map<String, Object> st = jdbc.queryForMap("SELECT owner_company_id, warehouse_id FROM stocktakes WHERE id = :s",
                byStocktake);
        List<Diff> counted = jdbc.query("""
                SELECT product_id, counted - expected AS diff, location, unit_cost FROM stocktake_lines
                WHERE stocktake_id = :s AND counted IS NOT NULL AND counted <> expected AND product_id IS NOT NULL
                ORDER BY line_no""", byStocktake, (rs, i) -> new Diff(rs.getObject("product_id", UUID.class),
                rs.getInt("diff"), rs.getString("location"), rs.getBigDecimal("unit_cost")));
        Map<UUID, PairFinder.Net> shortages = nets(counted, true);
        Map<UUID, PairFinder.Net> surpluses = nets(counted, false);
        List<PairFinder.Candidate> chosen = finder.find(shortages, surpluses, facts(stocktakeId, shortages, surpluses));
        Map<String, Object[]> existing = new HashMap<>(); // pair -> {id, status}
        jdbc.query("SELECT id, shortage_product_id, surplus_product_id, status FROM mixup_hints WHERE stocktake_id = :s",
                byStocktake, rs -> {
                    existing.put(rs.getObject(2, UUID.class) + ">" + rs.getObject(3, UUID.class),
                            new Object[] {rs.getObject(1, UUID.class), rs.getString(4)});
                });
        Instant now = clock.instant();
        Set<String> kept = new java.util.HashSet<>();
        for (PairFinder.Candidate c : chosen) {
            String key = c.shortage().productId() + ">" + c.surplus().productId();
            kept.add(key);
            Object[] known = existing.get(key);
            if (known != null && !MixupHint.NEW.equals(known[1])) {
                continue; // decided: stays as it was decided
            }
            MapSqlParameterSource p = new MapSqlParameterSource("sq", c.shortage().qty()).addValue("uq", c.surplus().qty())
                    .addValue("score", BigDecimal.valueOf(c.score()).setScale(2, RoundingMode.HALF_UP))
                    .addValue("diff", c.surplus().unitCost().subtract(c.shortage().unitCost())
                            .multiply(BigDecimal.valueOf(c.shortage().qty())).setScale(2, RoundingMode.HALF_UP));
            if (known == null) {
                jdbc.update("""
                        INSERT INTO mixup_hints (id, company_id, warehouse_id, source, stocktake_id, shortage_product_id,
                                                 surplus_product_id, shortage_qty, surplus_qty, score, value_diff, status,
                                                 created_at)
                        VALUES (:id, :c, :w, 'STOCKTAKE', :s, :x, :y, :sq, :uq, :score, :diff, 'NEW', :now)""",
                        p.addValue("id", UUID.randomUUID()).addValue("c", st.get("owner_company_id"))
                                .addValue("w", st.get("warehouse_id")).addValue("s", stocktakeId)
                                .addValue("x", c.shortage().productId()).addValue("y", c.surplus().productId())
                                .addValue("now", java.sql.Timestamp.from(now)));
            } else {
                jdbc.update("""
                        UPDATE mixup_hints SET shortage_qty = :sq, surplus_qty = :uq, score = :score, value_diff = :diff
                        WHERE id = :id""", p.addValue("id", known[0]));
            }
        }
        existing.forEach((key, known) -> {
            if (!kept.contains(key) && MixupHint.NEW.equals(known[1])) { // the counts changed: no longer a pair
                jdbc.update("DELETE FROM mixup_hints WHERE id = :id AND status = 'NEW'",
                        new MapSqlParameterSource("id", known[0]));
            }
        });
    }

    private static Map<UUID, PairFinder.Net> nets(List<Diff> counted, boolean shortage) {
        Map<UUID, Integer> sum = new LinkedHashMap<>();
        Map<UUID, Diff> first = new HashMap<>();
        for (Diff l : counted) {
            sum.merge(l.productId(), l.diff(), Integer::sum);
            if ((l.diff() < 0) == shortage) {
                first.putIfAbsent(l.productId(), l);
            }
        }
        Map<UUID, PairFinder.Net> out = new LinkedHashMap<>();
        sum.forEach((product, net) -> {
            if (shortage ? net < 0 : net > 0) {
                Diff l = first.get(product);
                out.put(product, new PairFinder.Net(product, Math.abs(net), l.location(),
                        l.unitCost() == null ? BigDecimal.ZERO : l.unitCost()));
            }
        });
        return out;
    }

    private Map<UUID, ProductFacts> facts(UUID stocktakeId, Map<UUID, PairFinder.Net> shortages, Map<UUID, PairFinder.Net> surpluses) {
        Map<UUID, PairFinder.Net> all = new HashMap<>(shortages);
        all.putAll(surpluses);
        Map<UUID, ProductFacts> out = new HashMap<>();
        if (all.isEmpty()) {
            return out;
        }
        // the warehouse's default location is no evidence of neighbourhood: such a line gives no location to the facts
        List<String> defaults = jdbc.queryForList("""
                SELECT l.code FROM warehouse_locations l JOIN stocktakes s ON s.warehouse_id = l.warehouse_id
                WHERE s.id = :s AND l.is_default""", new MapSqlParameterSource("s", stocktakeId), String.class);
        String defaultCode = defaults.isEmpty() ? null : defaults.getFirst();
        for (List<UUID> chunk : Chunks.of(all.keySet())) {
            jdbc.query("SELECT id, name, group_name, brand, gtin FROM products WHERE id IN (:ids)",
                    new MapSqlParameterSource("ids", chunk), rs -> {
                        UUID id = rs.getObject("id", UUID.class);
                        PairFinder.Net n = all.get(id);
                        String where = n.location() == null || n.location().isBlank() || n.location().equals(defaultCode)
                                ? null : n.location();
                        out.put(id, new ProductFacts(id, rs.getString("name"), rs.getString("group_name"),
                                rs.getString("brand"), rs.getString("gtin"), where, n.unitCost()));
                    });
        }
        return out;
    }

    // ------------------------------------------------------------------ list and decisions

    /** The newest {@code limit} hints (default 200, at most 1000), newest first. */
    @Transactional(readOnly = true)
    public List<HintView> list(String status, UUID warehouseId, boolean includeClosed, Integer limit) {
        if (status != null && !Set.of(MixupHint.NEW, MixupHint.ACCEPTED, MixupHint.DISMISSED).contains(status)) {
            throw new BadRequestException("status must be NEW, ACCEPTED or DISMISSED");
        }
        return views(hints.search(Caller.companyId(), status, warehouseId, includeClosed,
                org.springframework.data.domain.PageRequest.of(0, limit == null ? DEFAULT_LIMIT
                        : Math.min(MAX_LIMIT, Math.max(1, limit)))));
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
        // only ids before the locks: the hint itself is read after them, so the status check sees fresh data
        List<Optional<UUID>> probe = jdbc.query("SELECT stocktake_id FROM mixup_hints WHERE id = :id AND company_id = :c",
                new MapSqlParameterSource("id", id).addValue("c", company),
                (rs, i) -> Optional.ofNullable(rs.getObject(1, UUID.class)));
        if (probe.isEmpty()) {
            throw new NotFoundException("MIXUP_HINT_NOT_FOUND", "Hint not found");
        }
        // the stocktake row first (as posting does), then the hint: a decision cannot interleave with the posting
        Stocktake s = probe.getFirst().isEmpty() ? null : stocktakes.lockById(probe.getFirst().get()).orElse(null);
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

    /**
     * Port: called by the posting inside its transaction, before the accepted pairs are read. Deliberately not
     * {@code @Transactional}: the caller wraps it in a savepoint, and a failing participant of that savepoint must not
     * mark the posting's transaction rollback-only.
     */
    @Override
    public void refreshFor(UUID stocktakeId) {
        refreshJdbc(stocktakeId);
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
        for (List<UUID> chunk : Chunks.of(ids)) {
            jdbc.query("SELECT id, name FROM products WHERE id IN (:ids)", new MapSqlParameterSource("ids", chunk),
                    rs -> {
                        names.put(rs.getObject("id", UUID.class), rs.getString("name"));
                    });
        }
        Set<UUID> posted = new java.util.HashSet<>();
        Map<UUID, String[]> sources = new HashMap<>(); // stocktake -> {number, startedAt, postedAt}
        Set<UUID> stocktakeIds = list.stream().map(MixupHint::getStocktakeId).filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());
        for (List<UUID> chunk : Chunks.of(stocktakeIds)) {
            jdbc.query("SELECT id, number, started_at, posted_at, status FROM stocktakes WHERE id IN (:ids)",
                    new MapSqlParameterSource("ids", chunk), rs -> {
                        java.sql.Timestamp started = rs.getTimestamp("started_at");
                        java.sql.Timestamp postedAt = rs.getTimestamp("posted_at");
                        boolean isPosted = "POSTED".equals(rs.getString("status"));
                        sources.put(rs.getObject("id", UUID.class), new String[] {rs.getString("number"),
                                started == null ? null : started.toInstant().toString(),
                                isPosted && postedAt != null ? postedAt.toInstant().toString() : null});
                        if (isPosted) {
                            posted.add(rs.getObject("id", UUID.class));
                        }
                    });
        }
        Map<UUID, String> warehouseCodes = new HashMap<>();
        Set<UUID> warehouseIds = list.stream().map(MixupHint::getWarehouseId).collect(Collectors.toSet());
        for (List<UUID> chunk : Chunks.of(warehouseIds)) {
            jdbc.query("SELECT id, code FROM warehouses WHERE id IN (:ids)", new MapSqlParameterSource("ids", chunk),
                    rs -> {
                        warehouseCodes.put(rs.getObject("id", UUID.class), rs.getString("code"));
                    });
        }
        return list.stream().map(h -> new HintView(h.getId().toString(), h.getSource(),
                h.getStocktakeId() == null ? null : h.getStocktakeId().toString(),
                at(sources.get(h.getStocktakeId()), 0), at(sources.get(h.getStocktakeId()), 1),
                at(sources.get(h.getStocktakeId()), 2), h.getWarehouseId().toString(),
                warehouseCodes.get(h.getWarehouseId()),
                h.getShortageProductId().toString(), names.getOrDefault(h.getShortageProductId(), ""),
                h.getSurplusProductId().toString(), names.getOrDefault(h.getSurplusProductId(), ""),
                h.getShortageQty(), h.getSurplusQty(), h.getScore().doubleValue(), Dec.money(h.getValueDiff()),
                h.getStatus(), h.getDecidedBy(), h.getDecidedAt() == null ? null : h.getDecidedAt().toString(),
                h.getCreatedAt().toString(),
                MixupHint.NEW.equals(h.getStatus()) && !posted.contains(h.getStocktakeId()))).toList();
    }

    private static String at(String[] source, int i) {
        return source == null ? null : source[i];
    }
}
