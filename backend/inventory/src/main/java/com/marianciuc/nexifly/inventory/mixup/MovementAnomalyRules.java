package com.marianciuc.nexifly.inventory.mixup;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.mixup.ProductSimilarity.Prepared;
import com.marianciuc.nexifly.inventory.mixup.ProductSimilarity.ProductFacts;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Nightly rules that find a probable mix-up of two similar products from movements instead of a stocktake. They only
 * insert hints (status NEW, no deciding user yet) and pair memory; nothing is ever posted.
 *
 * <ul>
 *   <li>ISSUE_REFUSED: an issue of X was refused for insufficient stock while the similar Y lies idle in the same
 *       warehouse (no issue for {@code idleDays}).</li>
 *   <li>RECEIPT_ERROR: Y was refused after X (similar) was received and that receipt was never corrected.</li>
 *   <li>REPEATED_PAIR: the same pair came out of two consecutive posted stocktakes of a warehouse.</li>
 *   <li>MIRRORED_USAGE: over two consecutive windows the usage of X rises and that of Y falls by the same amount.</li>
 *   <li>Memory only: an RW and a PW of comparable size on one day (MANUAL_COMPENSATION), a receipt corrected by a PZK
 *       and followed by a receipt of the similar product from the same supplier (RECEIPT_CORRECTION).</li>
 * </ul>
 *
 * <p>Scaling: every rule starts from a small driving set (the company's refusals of the look-back window, receipts and
 * documents of that window, stocktake hints, products whose usage moved) and looks for similar products only among the
 * driving products or, for refusals, among at most {@code candidateLimit} products with stock in the same warehouse
 * that share a group, brand, GTIN prefix or first name word with the driving product. There is no all-pairs scan of
 * the catalogue.
 */
@Service
public class MovementAnomalyRules {

    static final String ISSUE_REFUSED = "ISSUE_REFUSED";
    static final String RECEIPT_ERROR = "RECEIPT_ERROR";
    static final String REPEATED_PAIR = "REPEATED_PAIR";
    static final String MIRRORED_USAGE = "MIRRORED_USAGE";

    private final NamedParameterJdbcTemplate jdbc;
    private final ProductSimilarity similarity;
    private final MixupProperties props;
    private final MixupPairMemory memory;
    private final Clock clock;

    public MovementAnomalyRules(NamedParameterJdbcTemplate jdbc, ProductSimilarity similarity, MixupProperties props,
                                MixupPairMemory memory, Clock clock) {
        this.jdbc = jdbc;
        this.similarity = similarity;
        this.props = props;
        this.memory = memory;
        this.clock = clock;
    }

    /** One run for a company; {@code today} is the Warsaw date the windows end on. Returns the hints created. */
    @Transactional
    public int run(UUID companyId, LocalDate today) {
        Run r = new Run(companyId, today);
        purge(r);
        rememberManualCompensations(r);
        rememberReceiptCorrections(r);
        r.remembered = memory.keys(companyId);
        List<Refusal> refusals = refusals(r);
        int created = issueRefused(r, refusals);
        created += receiptError(r, refusals);
        created += repeatedPair(r);
        created += mirroredUsage(r);
        return created;
    }

    // ------------------------------------------------------------------ run context

    private final class Run {
        final UUID company;
        final LocalDate today;
        final Instant end;
        final Instant now = clock.instant();
        Set<String> remembered = Set.of();

        Run(UUID company, LocalDate today) {
            this.company = company;
            this.today = today;
            this.end = today.plusDays(1).atStartOfDay(NexlifyTime.ZONE).toInstant();
        }

        Instant daysBeforeEnd(int days) {
            return end.minus(days, ChronoUnit.DAYS);
        }

        LocalDate lookbackDate() {
            return today.minusDays(props.lookbackDays());
        }
    }

    private record Refusal(UUID warehouseId, UUID productId, int deficit, Instant lastAt) {
    }

    private record Scored(ProductFacts facts, int onHand, double score) {
    }

    private void purge(Run r) {
        jdbc.update("DELETE FROM issue_refusals WHERE company_id = :c AND at < :from", new MapSqlParameterSource("c", r.company)
                .addValue("from", Timestamp.from(r.daysBeforeEnd(props.refusalRetentionDays()))));
    }

    // ------------------------------------------------------------------ pair memory (no hints)

    /** RW of X and PW of the similar Y, comparable size, same warehouse and day: somebody already fixed it by hand. */
    private void rememberManualCompensations(Run r) {
        List<Object[]> rows = jdbc.query("""
                SELECT rw.warehouse_id, rl.offer_id, pl.offer_id
                FROM stock_documents rw
                JOIN stock_document_lines rl ON rl.document_id = rw.id
                JOIN stock_documents pw ON pw.owner_company_id = rw.owner_company_id AND pw.warehouse_id = rw.warehouse_id
                     AND pw.type = 'PW' AND pw.status = 'POSTED' AND pw.doc_date = rw.doc_date
                JOIN stock_document_lines pl ON pl.document_id = pw.id AND pl.offer_id <> rl.offer_id
                WHERE rw.owner_company_id = :c AND rw.type = 'RW' AND rw.status = 'POSTED'
                  AND rw.doc_date >= :from AND rw.doc_date <= :to
                  AND rl.quantity > 0 AND pl.quantity > 0
                  AND least(rl.quantity, pl.quantity)::float8 / greatest(rl.quantity, pl.quantity) >= :ratio""",
                new MapSqlParameterSource("c", r.company).addValue("from", java.sql.Date.valueOf(r.lookbackDate()))
                        .addValue("to", java.sql.Date.valueOf(r.today)).addValue("ratio", props.quantityRatio() - 1e-9),
                (rs, i) -> new Object[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class)});
        rememberSimilar(r, rows, MixupPairMemory.MANUAL_COMPENSATION);
    }

    /** PZ of X corrected by a PZK, then a PZ of the similar Y from the same supplier within the "soon" window. */
    private void rememberReceiptCorrections(Run r) {
        List<Object[]> rows = jdbc.query("""
                SELECT d.warehouse_id, xl.offer_id, yl.offer_id
                FROM stock_documents d
                JOIN stock_document_lines xl ON xl.document_id = d.id
                JOIN stock_documents d2 ON d2.owner_company_id = d.owner_company_id AND d2.warehouse_id = d.warehouse_id
                     AND d2.type = 'PZ' AND d2.status = 'POSTED' AND d2.id <> d.id
                     AND d2.supplier_name = d.supplier_name
                     AND d2.doc_date >= d.doc_date AND d2.doc_date <= d.doc_date + :soon
                JOIN stock_document_lines yl ON yl.document_id = d2.id AND yl.offer_id <> xl.offer_id
                WHERE d.owner_company_id = :c AND d.type = 'PZ' AND d.status = 'POSTED' AND d.doc_date >= :from
                  AND coalesce(d.supplier_name, '') <> ''
                  AND EXISTS (SELECT 1 FROM stock_documents k WHERE k.owner_company_id = d.owner_company_id
                              AND k.type = 'PZK' AND k.status = 'POSTED' AND k.ref_doc_no = d.number)""",
                new MapSqlParameterSource("c", r.company).addValue("from", java.sql.Date.valueOf(r.lookbackDate()))
                        .addValue("soon", props.soonDays()),
                (rs, i) -> new Object[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class)});
        rememberSimilar(r, rows, MixupPairMemory.RECEIPT_CORRECTION);
    }

    private void rememberSimilar(Run r, List<Object[]> rows, String kind) {
        Map<UUID, Map<UUID, Prepared>> prepared = new HashMap<>();
        for (Object[] row : rows) {
            UUID wh = (UUID) row[0];
            UUID a = (UUID) row[1];
            UUID b = (UUID) row[2];
            Map<UUID, Prepared> inWh = prepared.computeIfAbsent(wh, w -> new HashMap<>());
            loadMissing(wh, inWh, List.of(a, b));
            if (inWh.containsKey(a) && inWh.containsKey(b)
                    && similarity.score(inWh.get(a), inWh.get(b)) >= similarity.threshold()) {
                memory.remember(r.company, wh, a, b, kind);
            }
        }
    }

    // ------------------------------------------------------------------ ISSUE_REFUSED

    private List<Refusal> refusals(Run r) {
        return jdbc.query("""
                SELECT warehouse_id, product_id, greatest(1, max(requested - available)) AS deficit, max(at) AS last_at
                FROM issue_refusals WHERE company_id = :c AND at >= :from AND at < :end
                GROUP BY warehouse_id, product_id""",
                new MapSqlParameterSource("c", r.company)
                        .addValue("from", Timestamp.from(r.daysBeforeEnd(props.lookbackDays())))
                        .addValue("end", Timestamp.from(r.end)),
                (rs, i) -> new Refusal(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getInt(3),
                        rs.getTimestamp(4).toInstant()));
    }

    private int issueRefused(Run r, List<Refusal> refusals) {
        int created = 0;
        Map<UUID, Map<UUID, Prepared>> prepared = new HashMap<>();
        for (Refusal refusal : refusals) {
            Map<UUID, Prepared> inWh = prepared.computeIfAbsent(refusal.warehouseId(), w -> new HashMap<>());
            loadMissing(refusal.warehouseId(), inWh, List.of(refusal.productId()));
            ProductFacts x = facts(refusal.warehouseId(), List.of(refusal.productId())).get(refusal.productId());
            if (x == null) {
                continue;
            }
            List<Scored> best = new ArrayList<>();
            Prepared px = similarity.prepare(x);
            for (Candidate c : candidates(r, refusal.warehouseId(), x)) {
                double s = scoreOf(r, refusal.warehouseId(), x.id(), px, c.facts().id(), similarity.prepare(c.facts()));
                if (s >= similarity.threshold()) {
                    best.add(new Scored(c.facts(), c.onHand(), s));
                }
            }
            best.sort(Comparator.comparingDouble(Scored::score).reversed());
            for (Scored y : best.stream().limit(props.maxHintsPerProduct()).toList()) {
                if (createHint(r, refusal.warehouseId(), ISSUE_REFUSED, x, y.facts(), refusal.deficit(), y.onHand(),
                        y.score())) {
                    created++;
                }
            }
        }
        return created;
    }

    private record Candidate(ProductFacts facts, int onHand) {
    }

    /** Idle products with stock in the same warehouse that share a group, brand, GTIN prefix or first name word. */
    private List<Candidate> candidates(Run r, UUID warehouseId, ProductFacts x) {
        String gtin = x.gtin() == null ? "" : x.gtin().trim();
        String word = x.name() == null ? "" : x.name().trim().split("\\s+", 2)[0].toLowerCase();
        return jdbc.query("""
                SELECT p.id, p.name, p.group_name, p.brand, p.gtin, p.unit_cost,
                       (SELECT min(NULLIF(b.location, '')) FROM batches b WHERE b.offer_id = p.id AND b.warehouse_id = :w) AS loc,
                       (SELECT coalesce(sum(b.on_hand), 0) FROM batches b WHERE b.offer_id = p.id AND b.warehouse_id = :w) AS on_hand
                FROM products p
                WHERE p.company_id = :c AND p.id <> :x AND p.status = 'ACTIVE'
                  AND EXISTS (SELECT 1 FROM batches b WHERE b.offer_id = p.id AND b.warehouse_id = :w AND b.on_hand > 0)
                  AND NOT EXISTS (SELECT 1 FROM batches b JOIN batch_movements m ON m.batch_id = b.id
                                  WHERE b.offer_id = p.id AND b.warehouse_id = :w AND m.quantity < 0
                                    AND m.document_type IN ('WZ', 'RW') AND m.at >= :idleFrom)
                  AND ((:grp <> '' AND p.group_name = :grp) OR (:brand <> '' AND p.brand = :brand)
                       OR (:gp <> '' AND left(p.gtin, 7) = :gp) OR lower(split_part(p.name, ' ', 1)) = :word)
                ORDER BY CASE WHEN (:grp <> '' AND p.group_name = :grp) OR (:brand <> '' AND p.brand = :brand)
                                   OR (:gp <> '' AND left(p.gtin, 7) = :gp) THEN 0 ELSE 1 END, p.id
                LIMIT :limit""",
                new MapSqlParameterSource("w", warehouseId).addValue("c", r.company).addValue("x", x.id())
                        .addValue("idleFrom", Timestamp.from(r.daysBeforeEnd(props.idleDays())))
                        .addValue("grp", x.groupName() == null ? "" : x.groupName())
                        .addValue("brand", x.brand() == null ? "" : x.brand())
                        .addValue("gp", gtin.length() >= 7 ? gtin.substring(0, 7) : "")
                        .addValue("word", word).addValue("limit", props.candidateLimit()),
                (rs, i) -> new Candidate(factsOf(rs), rs.getInt("on_hand")));
    }

    // ------------------------------------------------------------------ RECEIPT_ERROR

    /**
     * Y was refused although (by the receipts) it should have arrived: a similar X was received within the look-back
     * window before the refusal and nobody corrected that receipt with a PZK.
     */
    private int receiptError(Run r, List<Refusal> refusals) {
        int created = 0;
        Map<UUID, List<Refusal>> byWarehouse = new LinkedHashMap<>();
        refusals.forEach(f -> byWarehouse.computeIfAbsent(f.warehouseId(), w -> new ArrayList<>()).add(f));
        for (Map.Entry<UUID, List<Refusal>> entry : byWarehouse.entrySet()) {
            UUID wh = entry.getKey();
            Map<UUID, Received> received = receipts(r, wh);
            if (received.isEmpty()) {
                continue;
            }
            Map<UUID, ProductFacts> receivedFacts = facts(wh, received.keySet());
            Map<UUID, Prepared> receivedPrepared = new HashMap<>();
            receivedFacts.forEach((id, f) -> receivedPrepared.put(id, similarity.prepare(f)));
            Map<UUID, ProductFacts> refusedFacts = facts(wh, entry.getValue().stream().map(Refusal::productId).toList());
            for (Refusal refusal : entry.getValue()) {
                ProductFacts y = refusedFacts.get(refusal.productId());
                if (y == null) {
                    continue;
                }
                Prepared py = similarity.prepare(y);
                LocalDate refusedOn = refusal.lastAt().atZone(NexlifyTime.ZONE).toLocalDate();
                List<Scored> best = new ArrayList<>();
                for (Map.Entry<UUID, Received> rec : received.entrySet()) {
                    Prepared px = receivedPrepared.get(rec.getKey());
                    if (px == null || rec.getKey().equals(y.id()) || rec.getValue().firstDate().isAfter(refusedOn)) {
                        continue;
                    }
                    double s = scoreOf(r, wh, y.id(), py, rec.getKey(), px);
                    if (s >= similarity.threshold()) {
                        best.add(new Scored(receivedFacts.get(rec.getKey()), rec.getValue().quantity(), s));
                    }
                }
                best.sort(Comparator.comparingDouble(Scored::score).reversed());
                for (Scored x : best.stream().limit(props.maxHintsPerProduct()).toList()) {
                    if (createHint(r, wh, RECEIPT_ERROR, y, x.facts(), refusal.deficit(), x.onHand(), x.score())) {
                        created++;
                    }
                }
            }
        }
        return created;
    }

    private record Received(int quantity, LocalDate firstDate) {
    }

    /** Products received (PZ) in the look-back window whose receipt has no PZK. */
    private Map<UUID, Received> receipts(Run r, UUID warehouseId) {
        Map<UUID, Received> out = new HashMap<>();
        jdbc.query("""
                SELECT l.offer_id, sum(l.quantity) AS qty, min(d.doc_date) AS first_date
                FROM stock_documents d JOIN stock_document_lines l ON l.document_id = d.id
                WHERE d.owner_company_id = :c AND d.warehouse_id = :w AND d.type = 'PZ' AND d.status = 'POSTED'
                  AND d.doc_date >= :from AND l.offer_id IS NOT NULL
                  AND NOT EXISTS (SELECT 1 FROM stock_documents k WHERE k.owner_company_id = d.owner_company_id
                                  AND k.type = 'PZK' AND k.status = 'POSTED' AND k.ref_doc_no = d.number)
                GROUP BY l.offer_id""",
                new MapSqlParameterSource("c", r.company).addValue("w", warehouseId)
                        .addValue("from", java.sql.Date.valueOf(r.lookbackDate())),
                rs -> {
                    out.put(rs.getObject(1, UUID.class),
                            new Received(rs.getInt(2), rs.getDate(3).toLocalDate()));
                });
        return out;
    }

    // ------------------------------------------------------------------ REPEATED_PAIR

    private record StocktakeHint(UUID warehouseId, UUID stocktakeId, UUID shortage, UUID surplus, int shortageQty,
                                 int surplusQty, BigDecimal score, BigDecimal valueDiff, Instant startedAt) {
    }

    private int repeatedPair(Run r) {
        List<StocktakeHint> latest = jdbc.query("""
                SELECT h.warehouse_id, h.stocktake_id, h.shortage_product_id, h.surplus_product_id, h.shortage_qty,
                       h.surplus_qty, h.score, h.value_diff, s.started_at
                FROM mixup_hints h JOIN stocktakes s ON s.id = h.stocktake_id
                WHERE h.company_id = :c AND h.source = 'STOCKTAKE' AND s.status = 'POSTED'
                  AND s.posted_at >= :from AND s.posted_at < :end""",
                new MapSqlParameterSource("c", r.company)
                        .addValue("from", Timestamp.from(r.daysBeforeEnd(props.stocktakeDays())))
                        .addValue("end", Timestamp.from(r.end)),
                (rs, i) -> new StocktakeHint(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class), rs.getObject(4, UUID.class), rs.getInt(5), rs.getInt(6),
                        rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getTimestamp(9).toInstant()));
        int created = 0;
        for (StocktakeHint h : latest) {
            List<UUID> previous = jdbc.queryForList("""
                    SELECT id FROM stocktakes WHERE owner_company_id = :c AND warehouse_id = :w AND status = 'POSTED'
                      AND started_at < :at ORDER BY started_at DESC LIMIT 1""",
                    new MapSqlParameterSource("c", r.company).addValue("w", h.warehouseId())
                            .addValue("at", Timestamp.from(h.startedAt())), UUID.class);
            if (previous.isEmpty() || !stocktakeHasPair(previous.getFirst(), h.shortage(), h.surplus())) {
                continue; // no earlier stocktake, or it was clean for this pair
            }
            double score = h.score().doubleValue()
                    + (r.remembered.contains(MixupPairMemory.key(h.warehouseId(), h.shortage(), h.surplus()))
                    ? props.memoryBonus() : 0);
            if (insertHint(r, h.warehouseId(), REPEATED_PAIR, h.shortage(), h.surplus(), h.shortageQty(), h.surplusQty(),
                    Math.min(1.0, score), h.valueDiff())) {
                created++;
            }
        }
        return created;
    }

    private boolean stocktakeHasPair(UUID stocktakeId, UUID a, UUID b) {
        Integer n = jdbc.queryForObject("""
                SELECT count(*) FROM mixup_hints WHERE stocktake_id = :s AND source = 'STOCKTAKE'
                  AND ((shortage_product_id = :a AND surplus_product_id = :b)
                    OR (shortage_product_id = :b AND surplus_product_id = :a))""",
                new MapSqlParameterSource("s", stocktakeId).addValue("a", a).addValue("b", b), Integer.class);
        return n != null && n > 0;
    }

    // ------------------------------------------------------------------ MIRRORED_USAGE

    private record Usage(UUID productId, int previous, int current) {
    }

    private int mirroredUsage(Run r) {
        Instant currentFrom = r.daysBeforeEnd(props.usageWindowDays());
        Instant previousFrom = r.daysBeforeEnd(2 * props.usageWindowDays());
        Map<UUID, List<Usage>> byWarehouse = new LinkedHashMap<>();
        jdbc.query("""
                SELECT b.warehouse_id, b.offer_id,
                       coalesce(sum(CASE WHEN m.at < :cur THEN -m.quantity ELSE 0 END), 0) AS previous,
                       coalesce(sum(CASE WHEN m.at >= :cur THEN -m.quantity ELSE 0 END), 0) AS current
                FROM batch_movements m JOIN batches b ON b.id = m.batch_id
                WHERE b.seller_company_id = :c AND m.quantity < 0 AND m.document_type IN ('WZ', 'RW')
                  AND m.at >= :prev AND m.at < :end
                GROUP BY b.warehouse_id, b.offer_id""",
                new MapSqlParameterSource("c", r.company).addValue("cur", Timestamp.from(currentFrom))
                        .addValue("prev", Timestamp.from(previousFrom)).addValue("end", Timestamp.from(r.end)),
                rs -> {
                    byWarehouse.computeIfAbsent(rs.getObject(1, UUID.class), w -> new ArrayList<>())
                            .add(new Usage(rs.getObject(2, UUID.class), rs.getInt(3), rs.getInt(4)));
                });
        double ratio = props.usageRatio();
        int created = 0;
        for (Map.Entry<UUID, List<Usage>> entry : byWarehouse.entrySet()) {
            List<Usage> risers = entry.getValue().stream()
                    .filter(u -> u.previous() > 0 && u.current() >= u.previous() * ratio - 1e-9).toList();
            List<Usage> fallers = entry.getValue().stream()
                    .filter(u -> u.previous() > 0 && u.current() * ratio <= u.previous() + 1e-9).toList();
            if (risers.isEmpty() || fallers.isEmpty()) {
                continue;
            }
            UUID wh = entry.getKey();
            Set<UUID> ids = new HashSet<>();
            risers.forEach(u -> ids.add(u.productId()));
            fallers.forEach(u -> ids.add(u.productId()));
            Map<UUID, ProductFacts> facts = facts(wh, ids);
            Map<UUID, Prepared> prepared = new HashMap<>();
            facts.forEach((id, f) -> prepared.put(id, similarity.prepare(f)));
            for (Usage x : risers) {
                List<Scored> best = new ArrayList<>();
                Map<UUID, Usage> match = new HashMap<>();
                for (Usage y : fallers) {
                    int before = x.previous() + y.previous();
                    int after = x.current() + y.current();
                    if (x.productId().equals(y.productId()) || before < props.usageMinQty()
                            || Math.abs(after - before) > props.usageSumTolerance() * before + 1e-9
                            || !prepared.containsKey(x.productId()) || !prepared.containsKey(y.productId())) {
                        continue;
                    }
                    double s = scoreOf(r, wh, x.productId(), prepared.get(x.productId()), y.productId(),
                            prepared.get(y.productId()));
                    if (s >= similarity.threshold()) {
                        best.add(new Scored(facts.get(y.productId()), y.previous() - y.current(), s));
                        match.put(y.productId(), y);
                    }
                }
                best.sort(Comparator.comparingDouble(Scored::score).reversed());
                for (Scored y : best.stream().limit(props.maxHintsPerProduct()).toList()) {
                    if (createHint(r, wh, MIRRORED_USAGE, facts.get(x.productId()), y.facts(),
                            x.current() - x.previous(), y.onHand(), y.score())) {
                        created++;
                    }
                }
            }
        }
        return created;
    }

    // ------------------------------------------------------------------ scoring, facts, hints

    private double scoreOf(Run r, UUID warehouseId, UUID a, Prepared pa, UUID b, Prepared pb) {
        double s = similarity.score(pa, pb);
        if (r.remembered.contains(MixupPairMemory.key(warehouseId, a, b))) {
            s += props.memoryBonus();
        }
        return Math.min(1.0, s);
    }

    private void loadMissing(UUID warehouseId, Map<UUID, Prepared> into, Collection<UUID> ids) {
        List<UUID> missing = ids.stream().filter(id -> !into.containsKey(id)).toList();
        if (!missing.isEmpty()) {
            facts(warehouseId, missing).forEach((id, f) -> into.put(id, similarity.prepare(f)));
        }
    }

    private Map<UUID, ProductFacts> facts(UUID warehouseId, Collection<UUID> ids) {
        Map<UUID, ProductFacts> out = new HashMap<>();
        if (ids.isEmpty()) {
            return out;
        }
        jdbc.query("""
                SELECT p.id, p.name, p.group_name, p.brand, p.gtin, p.unit_cost,
                       (SELECT min(NULLIF(b.location, '')) FROM batches b WHERE b.offer_id = p.id AND b.warehouse_id = :w) AS loc
                FROM products p WHERE p.id IN (:ids)""",
                new MapSqlParameterSource("w", warehouseId).addValue("ids", ids), rs -> {
                    ProductFacts f = factsOf(rs);
                    out.put(f.id(), f);
                });
        return out;
    }

    private static ProductFacts factsOf(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ProductFacts(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("group_name"),
                rs.getString("brand"), rs.getString("gtin"), rs.getString("loc"), rs.getBigDecimal("unit_cost"));
    }

    private boolean createHint(Run r, UUID warehouseId, String source, ProductFacts shortage, ProductFacts surplus,
                               int shortageQty, int surplusQty, double score) {
        BigDecimal cs = shortage.unitCost() == null ? BigDecimal.ZERO : shortage.unitCost();
        BigDecimal cu = surplus.unitCost() == null ? BigDecimal.ZERO : surplus.unitCost();
        BigDecimal diff = BigDecimal.valueOf(shortageQty).multiply(cu.subtract(cs)).setScale(2, RoundingMode.HALF_UP);
        return insertHint(r, warehouseId, source, shortage.id(), surplus.id(), shortageQty, surplusQty, score, diff);
    }

    /** Skips a pair that already has a NEW hint of this source, or any hint of it inside the cooldown window. */
    private boolean insertHint(Run r, UUID warehouseId, String source, UUID shortage, UUID surplus, int shortageQty,
                               int surplusQty, double score, BigDecimal valueDiff) {
        MapSqlParameterSource p = new MapSqlParameterSource("c", r.company).addValue("w", warehouseId)
                .addValue("s", source).addValue("a", shortage).addValue("b", surplus)
                .addValue("cool", Timestamp.from(r.now.minus(props.cooldownDays(), ChronoUnit.DAYS)));
        Integer open = jdbc.queryForObject("""
                SELECT count(*) FROM mixup_hints WHERE company_id = :c AND warehouse_id = :w AND source = :s
                  AND stocktake_id IS NULL
                  AND ((shortage_product_id = :a AND surplus_product_id = :b)
                    OR (shortage_product_id = :b AND surplus_product_id = :a))
                  AND (status = 'NEW' OR created_at >= :cool)""", p, Integer.class);
        if (open != null && open > 0) {
            return false;
        }
        p.addValue("id", UUID.randomUUID()).addValue("sq", shortageQty).addValue("uq", surplusQty)
                .addValue("score", BigDecimal.valueOf(score).setScale(2, RoundingMode.HALF_UP))
                .addValue("diff", valueDiff).addValue("now", Timestamp.from(r.now));
        return jdbc.update("""
                INSERT INTO mixup_hints (id, company_id, warehouse_id, source, shortage_product_id, surplus_product_id,
                                         shortage_qty, surplus_qty, score, value_diff, status, created_at)
                VALUES (:id, :c, :w, :s, :a, :b, :sq, :uq, :score, :diff, 'NEW', :now)
                ON CONFLICT DO NOTHING""", p) > 0;
    }
}
