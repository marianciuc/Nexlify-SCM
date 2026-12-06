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

    private record Fact(ProductFacts facts, Prepared prepared) {
    }

    private final class Run {
        final UUID company;
        final LocalDate today;
        /** Refusals, receipts and idle checks look up to the end of today (the run may be triggered at any time). */
        final Instant end;
        /** Usage windows end at the start of today: the night run compares two full windows of the same length. */
        final Instant usageEnd;
        final Instant now = clock.instant();
        Set<String> remembered = Set.of();
        final Map<UUID, Map<UUID, Fact>> facts = new HashMap<>();

        Run(UUID company, LocalDate today) {
            this.company = company;
            this.today = today;
            this.end = today.plusDays(1).atStartOfDay(NexlifyTime.ZONE).toInstant();
            this.usageEnd = today.atStartOfDay(NexlifyTime.ZONE).toInstant();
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

    private record Scored(ProductFacts facts, int qty, double score) {
    }

    private void purge(Run r) {
        jdbc.update("DELETE FROM issue_refusals WHERE company_id = :c AND at < :from", new MapSqlParameterSource("c", r.company)
                .addValue("from", Timestamp.from(r.daysBeforeEnd(props.refusalRetentionDays()))));
    }

    // ------------------------------------------------------------------ pair memory (no hints)

    /**
     * RW of X and PW of Y with the same quantity in one warehouse on one day: somebody already fixed it by hand. Only
     * small hand-made documents count (an opening balance holds every product of a warehouse and is never one).
     */
    private void rememberManualCompensations(Run r) {
        List<Object[]> rows = jdbc.query("""
                SELECT rw.warehouse_id, rl.offer_id, pl.offer_id
                FROM stock_documents rw
                JOIN stock_documents pw ON pw.owner_company_id = rw.owner_company_id AND pw.warehouse_id = rw.warehouse_id
                     AND pw.type = 'PW' AND pw.status = 'POSTED' AND pw.doc_date = rw.doc_date AND NOT pw.opening_balance
                JOIN stock_document_lines rl ON rl.document_id = rw.id
                JOIN stock_document_lines pl ON pl.document_id = pw.id AND pl.quantity = rl.quantity
                     AND pl.offer_id <> rl.offer_id
                WHERE rw.owner_company_id = :c AND rw.type = 'RW' AND rw.status = 'POSTED' AND NOT rw.opening_balance
                  AND rw.doc_date >= :from AND rw.doc_date <= :to AND rl.quantity > 0
                  AND (SELECT count(*) FROM stock_document_lines c WHERE c.document_id = rw.id) <= :maxLines
                  AND (SELECT count(*) FROM stock_document_lines c WHERE c.document_id = pw.id) <= :maxLines
                LIMIT 20000""",
                new MapSqlParameterSource("c", r.company).addValue("from", java.sql.Date.valueOf(r.lookbackDate()))
                        .addValue("to", java.sql.Date.valueOf(r.today))
                        .addValue("maxLines", props.manualCompensationMaxLines()),
                (rs, i) -> new Object[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class)});
        rememberSimilar(r, rows, MixupPairMemory.MANUAL_COMPENSATION);
    }

    /**
     * A PZK corrected lines of a PZ of X, and the same supplier delivered Y within the "soon" window: only the lines the
     * PZK actually changed (allocated cost differs from 0) are paired, with the lines of the later PZ.
     */
    private void rememberReceiptCorrections(Run r) {
        List<Object[]> rows = jdbc.query("""
                SELECT DISTINCT d.warehouse_id, kl.offer_id, yl.offer_id
                FROM stock_documents k
                JOIN stock_document_lines kl ON kl.document_id = k.id AND kl.allocated <> 0 AND kl.offer_id IS NOT NULL
                JOIN stock_documents d ON d.owner_company_id = k.owner_company_id AND d.number = k.ref_doc_no
                     AND d.type = 'PZ' AND d.status = 'POSTED'
                JOIN stock_documents d2 ON d2.owner_company_id = d.owner_company_id AND d2.warehouse_id = d.warehouse_id
                     AND d2.type = 'PZ' AND d2.status = 'POSTED' AND d2.id <> d.id
                     AND d2.supplier_name = d.supplier_name
                     AND d2.doc_date >= d.doc_date AND d2.doc_date <= d.doc_date + :soon
                JOIN stock_document_lines yl ON yl.document_id = d2.id AND yl.offer_id IS NOT NULL
                     AND yl.offer_id <> kl.offer_id
                WHERE k.owner_company_id = :c AND k.type = 'PZK' AND k.status = 'POSTED' AND d.doc_date >= :from
                  AND coalesce(d.supplier_name, '') <> ''
                LIMIT 20000""",
                new MapSqlParameterSource("c", r.company).addValue("from", java.sql.Date.valueOf(r.lookbackDate()))
                        .addValue("soon", props.soonDays()),
                (rs, i) -> new Object[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class)});
        rememberSimilar(r, rows, MixupPairMemory.RECEIPT_CORRECTION);
    }

    /** One facts query per warehouse for every product involved, then the cheap checks in memory. */
    private void rememberSimilar(Run r, List<Object[]> rows, String kind) {
        Map<UUID, Set<UUID>> ids = new HashMap<>();
        for (Object[] row : rows) {
            Set<UUID> in = ids.computeIfAbsent((UUID) row[0], w -> new HashSet<>());
            in.add((UUID) row[1]);
            in.add((UUID) row[2]);
        }
        ids.forEach((wh, set) -> facts(r, wh, set));
        for (Object[] row : rows) {
            UUID wh = (UUID) row[0];
            Fact a = r.facts.get(wh).get((UUID) row[1]);
            Fact b = r.facts.get(wh).get((UUID) row[2]);
            if (a != null && b != null && similar(a.prepared(), b.prepared())) {
                memory.remember(r.company, wh, a.facts().id(), b.facts().id(), kind);
            }
        }
    }

    // ------------------------------------------------------------------ ISSUE_REFUSED

    /**
     * Genuine shortages only: refusals where the whole product (all batches of the warehouse) was short at the time,
     * that were not followed by a successful issue of the product, and that stock has not covered since.
     */
    private List<Refusal> refusals(Run r) {
        return jdbc.query("""
                SELECT f.warehouse_id, f.product_id,
                       greatest(1, max(f.requested - coalesce(f.product_available, f.available))) AS deficit,
                       max(f.at) AS last_at
                FROM issue_refusals f
                WHERE f.company_id = :c AND f.at >= :from AND f.at < :end
                  AND (f.product_available IS NULL OR f.product_available < f.requested)
                GROUP BY f.warehouse_id, f.product_id
                HAVING NOT EXISTS (SELECT 1 FROM batches b JOIN batch_movements m ON m.batch_id = b.id
                                   WHERE b.seller_company_id = :c AND b.offer_id = f.product_id
                                     AND b.warehouse_id = f.warehouse_id AND m.quantity < 0
                                     AND m.document_type IN ('WZ', 'RW', 'MM') AND m.at > max(f.at))
                   AND (SELECT coalesce(sum(b.on_hand - b.reserved - b.blocked), 0) FROM batches b
                        WHERE b.seller_company_id = :c AND b.offer_id = f.product_id
                          AND b.warehouse_id = f.warehouse_id) < max(f.requested)""",
                new MapSqlParameterSource("c", r.company)
                        .addValue("from", Timestamp.from(r.daysBeforeEnd(props.lookbackDays())))
                        .addValue("end", Timestamp.from(r.end)),
                (rs, i) -> new Refusal(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getInt(3),
                        rs.getTimestamp(4).toInstant()));
    }

    private Map<UUID, List<Refusal>> byWarehouse(List<Refusal> refusals) {
        Map<UUID, List<Refusal>> out = new LinkedHashMap<>();
        refusals.forEach(f -> out.computeIfAbsent(f.warehouseId(), w -> new ArrayList<>()).add(f));
        return out;
    }

    private int issueRefused(Run r, List<Refusal> refusals) {
        int created = 0;
        for (Map.Entry<UUID, List<Refusal>> entry : byWarehouse(refusals).entrySet()) {
            UUID wh = entry.getKey();
            facts(r, wh, entry.getValue().stream().map(Refusal::productId).toList());
            for (Refusal refusal : entry.getValue()) {
                Fact x = r.facts.get(wh).get(refusal.productId());
                if (x == null) {
                    continue;
                }
                List<Scored> best = new ArrayList<>();
                for (Candidate c : candidates(r, wh, x.facts())) {
                    double s = pairScore(r, wh, x, c.fact());
                    if (s >= 0) {
                        best.add(new Scored(c.fact().facts(), c.onHand(), s));
                    }
                }
                best.sort(Comparator.comparingDouble(Scored::score).reversed());
                for (Scored y : best.stream().limit(props.movementMaxHintsPerProduct()).toList()) {
                    if (createHint(r, wh, ISSUE_REFUSED, x.facts(), y.facts(), refusal.deficit(), y.qty(), y.score())) {
                        created++;
                    }
                }
            }
        }
        return created;
    }

    private record Candidate(Fact fact, int onHand) {
    }

    /** Idle products with stock in the same warehouse that share a group, brand, GTIN prefix or first name word. */
    private List<Candidate> candidates(Run r, UUID warehouseId, ProductFacts x) {
        String gtin = x.gtin() == null ? "" : x.gtin().trim();
        String word = x.name() == null ? "" : x.name().trim().split("\\s+", 2)[0].toLowerCase();
        List<Candidate> out = jdbc.query("""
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
                (rs, i) -> {
                    ProductFacts f = factsOf(rs);
                    return new Candidate(new Fact(f, similarity.prepare(f)), rs.getInt("on_hand"));
                });
        return out;
    }

    // ------------------------------------------------------------------ RECEIPT_ERROR

    private record Received(int quantity, int free, LocalDate firstDate, Instant lastAt) {
    }

    /**
     * Y was refused although a similar X was received within the look-back window before the refusal and nobody
     * corrected that receipt with a PZK; X still has at least Y's deficit in stock, and X's last receipt is later than
     * Y's last successful issue.
     */
    private int receiptError(Run r, List<Refusal> refusals) {
        int created = 0;
        for (Map.Entry<UUID, List<Refusal>> entry : byWarehouse(refusals).entrySet()) {
            UUID wh = entry.getKey();
            Map<UUID, Received> received = receipts(r, wh);
            if (received.isEmpty()) {
                continue;
            }
            List<UUID> refusedIds = entry.getValue().stream().map(Refusal::productId).toList();
            facts(r, wh, received.keySet());
            facts(r, wh, refusedIds);
            Map<UUID, Instant> lastIssue = lastIssues(r, wh, refusedIds);
            for (Refusal refusal : entry.getValue()) {
                Fact y = r.facts.get(wh).get(refusal.productId());
                if (y == null) {
                    continue;
                }
                LocalDate refusedOn = refusal.lastAt().atZone(NexlifyTime.ZONE).toLocalDate();
                Instant issued = lastIssue.get(refusal.productId());
                List<Scored> best = new ArrayList<>();
                for (Map.Entry<UUID, Received> rec : received.entrySet()) {
                    Fact x = r.facts.get(wh).get(rec.getKey());
                    Received in = rec.getValue();
                    if (x == null || rec.getKey().equals(y.facts().id()) || in.firstDate().isAfter(refusedOn)
                            || in.free() < refusal.deficit() || issued != null && !in.lastAt().isAfter(issued)) {
                        continue;
                    }
                    double s = pairScore(r, wh, y, x);
                    if (s >= 0) {
                        best.add(new Scored(x.facts(), in.quantity(), s));
                    }
                }
                best.sort(Comparator.comparingDouble(Scored::score).reversed());
                for (Scored x : best.stream().limit(props.movementMaxHintsPerProduct()).toList()) {
                    if (createHint(r, wh, RECEIPT_ERROR, y.facts(), x.facts(), refusal.deficit(), x.qty(), x.score())) {
                        created++;
                    }
                }
            }
        }
        return created;
    }

    /** Products received (PZ) in the look-back window whose receipt has no PZK and that still have stock. */
    private Map<UUID, Received> receipts(Run r, UUID warehouseId) {
        Map<UUID, Received> out = new HashMap<>();
        jdbc.query("""
                SELECT l.offer_id, sum(l.quantity) AS qty, min(d.doc_date) AS first_date, max(d.posted_at) AS last_at,
                       (SELECT coalesce(sum(b.on_hand - b.reserved - b.blocked), 0) FROM batches b
                        WHERE b.seller_company_id = :c AND b.offer_id = l.offer_id AND b.warehouse_id = :w) AS free
                FROM stock_documents d JOIN stock_document_lines l ON l.document_id = d.id
                WHERE d.owner_company_id = :c AND d.warehouse_id = :w AND d.type = 'PZ' AND d.status = 'POSTED'
                  AND d.doc_date >= :from AND l.offer_id IS NOT NULL
                  AND NOT EXISTS (SELECT 1 FROM stock_documents k WHERE k.owner_company_id = d.owner_company_id
                                  AND k.type = 'PZK' AND k.status = 'POSTED' AND k.ref_doc_no = d.number)
                GROUP BY l.offer_id""",
                new MapSqlParameterSource("c", r.company).addValue("w", warehouseId)
                        .addValue("from", java.sql.Date.valueOf(r.lookbackDate())),
                rs -> {
                    int free = rs.getInt("free");
                    if (free > 0) {
                        out.put(rs.getObject(1, UUID.class), new Received(rs.getInt(2), free,
                                rs.getDate(3).toLocalDate(), rs.getTimestamp(4).toInstant()));
                    }
                });
        return out;
    }

    private Map<UUID, Instant> lastIssues(Run r, UUID warehouseId, Collection<UUID> products) {
        Map<UUID, Instant> out = new HashMap<>();
        jdbc.query("""
                SELECT b.offer_id, max(m.at) FROM batches b JOIN batch_movements m ON m.batch_id = b.id
                WHERE b.seller_company_id = :c AND b.warehouse_id = :w AND b.offer_id IN (:ids) AND m.quantity < 0
                  AND m.document_type IN ('WZ', 'RW', 'MM')
                GROUP BY b.offer_id""",
                new MapSqlParameterSource("c", r.company).addValue("w", warehouseId).addValue("ids", products),
                rs -> {
                    out.put(rs.getObject(1, UUID.class), rs.getTimestamp(2).toInstant());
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
            // the previous stocktake of the warehouse that counted X or Y; one that did not (another zone) says nothing
            List<UUID> previous = jdbc.queryForList("""
                    SELECT s.id FROM stocktakes s
                    WHERE s.owner_company_id = :c AND s.warehouse_id = :w AND s.status = 'POSTED' AND s.started_at < :at
                      AND EXISTS (SELECT 1 FROM stocktake_lines l WHERE l.stocktake_id = s.id
                                  AND l.product_id IN (:a, :b))
                    ORDER BY s.started_at DESC LIMIT 1""",
                    new MapSqlParameterSource("c", r.company).addValue("w", h.warehouseId())
                            .addValue("at", Timestamp.from(h.startedAt())).addValue("a", h.shortage())
                            .addValue("b", h.surplus()), UUID.class);
            if (previous.isEmpty() || !stocktakeHasPair(previous.getFirst(), h.shortage(), h.surplus())) {
                continue; // no earlier stocktake of these products, or it was clean for this pair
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
        Instant currentFrom = r.usageEnd.minus(props.usageWindowDays(), ChronoUnit.DAYS);
        Instant previousFrom = r.usageEnd.minus(2L * props.usageWindowDays(), ChronoUnit.DAYS);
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
                        .addValue("prev", Timestamp.from(previousFrom)).addValue("end", Timestamp.from(r.usageEnd)),
                rs -> {
                    byWarehouse.computeIfAbsent(rs.getObject(1, UUID.class), w -> new ArrayList<>())
                            .add(new Usage(rs.getObject(2, UUID.class), rs.getInt(3), rs.getInt(4)));
                });
        double ratio = props.usageRatio();
        int created = 0;
        for (Map.Entry<UUID, List<Usage>> entry : byWarehouse.entrySet()) {
            // each product needs the minimum on its own: 1 -> 2 is not a signal
            List<Usage> risers = entry.getValue().stream().filter(u -> u.previous() >= props.usageMinQty()
                    && u.current() >= u.previous() * ratio - 1e-9).toList();
            List<Usage> fallers = entry.getValue().stream().filter(u -> u.previous() >= props.usageMinQty()
                    && u.current() * ratio <= u.previous() + 1e-9).toList();
            if (risers.isEmpty() || fallers.isEmpty()) {
                continue;
            }
            UUID wh = entry.getKey();
            Set<UUID> ids = new HashSet<>();
            risers.forEach(u -> ids.add(u.productId()));
            fallers.forEach(u -> ids.add(u.productId()));
            facts(r, wh, ids);
            Map<UUID, Fact> facts = r.facts.get(wh);
            for (Usage x : risers) {
                List<Scored> best = new ArrayList<>();
                for (Usage y : fallers) {
                    int before = x.previous() + y.previous();
                    int after = x.current() + y.current();
                    if (x.productId().equals(y.productId())
                            || Math.abs(after - before) > props.usageSumTolerance() * before + 1e-9
                            || facts.get(x.productId()) == null || facts.get(y.productId()) == null) {
                        continue;
                    }
                    double s = pairScore(r, wh, facts.get(x.productId()), facts.get(y.productId()));
                    if (s >= 0) {
                        best.add(new Scored(facts.get(y.productId()).facts(), y.previous() - y.current(), s));
                    }
                }
                best.sort(Comparator.comparingDouble(Scored::score).reversed());
                for (Scored y : best.stream().limit(props.movementMaxHintsPerProduct()).toList()) {
                    if (createHint(r, wh, MIRRORED_USAGE, facts.get(x.productId()).facts(), y.facts(),
                            x.current() - x.previous(), y.qty(), y.score())) {
                        created++;
                    }
                }
            }
        }
        return created;
    }

    // ------------------------------------------------------------------ scoring, facts, hints

    /** Name floor and pair threshold of the movement rules (without the memory bonus). */
    private boolean similar(Prepared a, Prepared b) {
        return similarity.nameSimilarity(a, b) >= props.movementMinNameSimilarity() - 1e-9
                && similarity.score(a, b) >= similarity.threshold() - 1e-9;
    }

    /** Score of a movement pair (+ memory bonus, capped at 1.0), or -1 when the names are too different or it is low. */
    private double pairScore(Run r, UUID warehouseId, Fact a, Fact b) {
        if (similarity.nameSimilarity(a.prepared(), b.prepared()) < props.movementMinNameSimilarity() - 1e-9) {
            return -1;
        }
        double s = similarity.score(a.prepared(), b.prepared());
        if (r.remembered.contains(MixupPairMemory.key(warehouseId, a.facts().id(), b.facts().id()))) {
            s += props.memoryBonus();
        }
        s = Math.min(1.0, s);
        return s >= similarity.threshold() - 1e-9 ? s : -1;
    }

    /** Loads (once per run and warehouse) the facts of the products not known yet; company predicate included. */
    private void facts(Run r, UUID warehouseId, Collection<UUID> ids) {
        Map<UUID, Fact> cache = r.facts.computeIfAbsent(warehouseId, w -> new HashMap<>());
        List<UUID> missing = ids.stream().filter(id -> !cache.containsKey(id)).distinct().toList();
        for (int from = 0; from < missing.size(); from += 1000) {
            List<UUID> chunk = missing.subList(from, Math.min(missing.size(), from + 1000));
            chunk.forEach(id -> cache.put(id, null));
            jdbc.query("""
                    SELECT p.id, p.name, p.group_name, p.brand, p.gtin, p.unit_cost,
                           (SELECT min(NULLIF(b.location, '')) FROM batches b WHERE b.offer_id = p.id AND b.warehouse_id = :w) AS loc
                    FROM products p WHERE p.company_id = :c AND p.id IN (:ids)""",
                    new MapSqlParameterSource("w", warehouseId).addValue("c", r.company).addValue("ids", chunk),
                    rs -> {
                        ProductFacts f = factsOf(rs);
                        cache.put(f.id(), new Fact(f, similarity.prepare(f)));
                    });
        }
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
