package com.marianciuc.nexifly.rfq.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Bid comparison (note 23 §4, SCR-119/120): landed cost, deviation from target, scores, best whole bid, cheapest
 * per-line split and the future orders of an award plan. Same formulas as {@code frontend/src/api/rfq/buyer-math.ts}
 * so the server and the comparison screen agree to the grosz.
 */
public final class BidMath {
    private BidMath() {
    }

    public static final double SUBSTITUTE_FACTOR = 0.95;
    public static final int VAT_RATE = 23;
    static final long MAX_COMBINATIONS = 50_000;

    /** A request line as far as the comparison is concerned. */
    public record LineRef(String id, BigDecimal quantity, String targetPrice) {
    }

    public record QuoteLine(String rfqLineId, long unitPrice, BigDecimal quantity, boolean substitute) {
        long value() {
            return Cents.times(unitPrice, quantity);
        }
    }

    /** A bid as compared by the buyer: offered lines, delivery quote, seller reliability. */
    public record Quote(String sellerId, String sellerName, List<QuoteLine> lines, long deliveryTotal, Long base,
                        Map<String, Long> perLine, double reliability, int leadTimeDays, boolean awardable) {

        public QuoteLine line(String lineId) {
            return lines.stream().filter(l -> l.rfqLineId().equals(lineId) && l.quantity().signum() > 0)
                    .findFirst().orElse(null);
        }

        List<String> offeredIds() {
            return lines.stream().filter(l -> l.quantity().signum() > 0).map(QuoteLine::rfqLineId).toList();
        }
    }

    // ------------------------------------------------------------------ landed cost

    public static long goods(Quote q, Set<String> subset) {
        return q.lines().stream()
                .filter(l -> l.quantity().signum() > 0 && (subset == null || subset.contains(l.rfqLineId())))
                .mapToLong(QuoteLine::value).sum();
    }

    /**
     * Delivery for a subset of the bid's lines: all offered → the quoted total; otherwise base + per-line parts
     * when the quote carries the split, else {@code total × (0,6 + 0,4 × value share)}.
     */
    public static long delivery(Quote q, Set<String> subset) {
        List<String> offered = q.offeredIds();
        List<String> chosen = subset == null ? offered : offered.stream().filter(subset::contains).toList();
        if (chosen.isEmpty()) {
            return 0;
        }
        if (chosen.size() == offered.size()) {
            return q.deliveryTotal();
        }
        if (q.base() != null && q.perLine() != null) {
            return q.base() + chosen.stream().mapToLong(id -> q.perLine().getOrDefault(id, 0L)).sum();
        }
        long all = goods(q, null);
        double share = all == 0 ? 0 : (double) goods(q, Set.copyOf(chosen)) / all;
        return Math.round(q.deliveryTotal() * (0.6 + 0.4 * share));
    }

    public static long landedTotal(Quote q) {
        return goods(q, null) + delivery(q, null);
    }

    /** Landed unit price in grosze: unit price + the line's share of delivery (proportional to line value). */
    public static long landedUnit(Quote q, QuoteLine line) {
        long goods = goods(q, null);
        double factor = goods == 0 ? 1 : 1 + (double) q.deliveryTotal() / goods;
        return Math.round(line.unitPrice() * factor);
    }

    /** Deviation of a unit price from the target in percent points, one decimal; 0 without a target. */
    public static double deviationPct(long price, String target) {
        long t = Cents.of(target);
        if (t == 0) {
            return 0;
        }
        return Math.round((price - t) * 1000.0 / t) / 10.0;
    }

    public static long targetTotal(List<LineRef> lines) {
        return lines.stream().mapToLong(l -> Cents.times(Cents.of(l.targetPrice()), l.quantity())).sum();
    }

    public static boolean isFull(List<LineRef> lines, Quote q) {
        return lines.stream().allMatch(l -> {
            QuoteLine ql = q.line(l.id());
            return ql != null && ql.quantity().compareTo(l.quantity()) >= 0;
        });
    }

    // ------------------------------------------------------------------ scores

    /**
     * Bid score 0–100 per seller: weighted price (best landed per line / mine, substitutes × 0,95), lead time
     * (shortest / mine), completeness (lines quoted) and seller reliability.
     */
    public static Map<String, Integer> scores(List<LineRef> lines, List<Quote> quotes, Rfq.Weights w) {
        List<Quote> valid = quotes.stream().filter(Quote::awardable).toList();
        int minLead = valid.stream().mapToInt(Quote::leadTimeDays).filter(d -> d > 0).min().orElse(0);
        Map<String, Long> bestLanded = new HashMap<>();
        for (LineRef line : lines) {
            valid.stream().map(q -> {
                QuoteLine ql = q.line(line.id());
                return ql == null ? null : landedUnit(q, ql);
            }).filter(java.util.Objects::nonNull).min(Long::compare).ifPresent(v -> bestLanded.put(line.id(), v));
        }
        Map<String, Integer> result = new LinkedHashMap<>();
        for (Quote q : quotes) {
            List<LineRef> quoted = lines.stream().filter(l -> q.line(l.id()) != null).toList();
            double price = 0;
            for (LineRef l : quoted) {
                QuoteLine ql = q.line(l.id());
                long mine = landedUnit(q, ql);
                double ratio = mine == 0 ? 0 : Math.min(1, (double) bestLanded.getOrDefault(l.id(), mine) / mine);
                price += ratio * (ql.substitute() ? SUBSTITUTE_FACTOR : 1);
            }
            price = quoted.isEmpty() ? 0 : price / quoted.size();
            double lead = q.leadTimeDays() > 0 && minLead > 0 ? Math.min(1, (double) minLead / q.leadTimeDays()) : 0;
            double completeness = lines.isEmpty() ? 0 : (double) quoted.size() / lines.size();
            double total = w.price() * price + w.leadTime() * lead + w.completeness() * completeness
                    + w.reliability() * (q.reliability() / 100);
            result.put(q.sellerId(), (int) Math.round(total * 100));
        }
        return result;
    }

    // ------------------------------------------------------------------ award proposals

    public record WholeOption(String sellerId, long total) {
    }

    /** Cheapest full bid by landed total. */
    public static WholeOption bestWhole(List<LineRef> lines, List<Quote> quotes) {
        return quotes.stream().filter(q -> q.awardable() && isFull(lines, q))
                .min(Comparator.comparingLong(BidMath::landedTotal))
                .map(q -> new WholeOption(q.sellerId(), landedTotal(q))).orElse(null);
    }

    /** Landed total of an assignment line → seller (delivery re-quoted per seller for its lines). */
    public static long assignmentTotal(List<LineRef> lines, List<Quote> quotes, Map<String, String> assignment) {
        Map<String, Set<String>> bySeller = new LinkedHashMap<>();
        for (LineRef line : lines) {
            String seller = assignment.get(line.id());
            if (seller != null) {
                bySeller.computeIfAbsent(seller, k -> new java.util.LinkedHashSet<>()).add(line.id());
            }
        }
        long total = 0;
        for (var entry : bySeller.entrySet()) {
            Quote q = find(quotes, entry.getKey());
            if (q != null) {
                total += goods(q, entry.getValue()) + delivery(q, entry.getValue());
            }
        }
        return total;
    }

    public record Split(Map<String, String> assignment, long total) {
    }

    /** Cheapest per-line award: exhaustive for small requests, greedy by landed unit price beyond 50 000 combos. */
    public static Split bestSplit(List<LineRef> lines, List<Quote> quotes) {
        List<Quote> valid = quotes.stream().filter(Quote::awardable).toList();
        List<List<String>> options = lines.stream()
                .map(l -> valid.stream().filter(q -> q.line(l.id()) != null).map(Quote::sellerId).toList())
                .toList();
        if (options.stream().allMatch(List::isEmpty)) {
            return null;
        }
        long combos = 1;
        for (List<String> o : options) {
            combos = Math.min(Long.MAX_VALUE / 64, combos * Math.max(1, o.size()));
        }
        Map<String, String> best = new LinkedHashMap<>();
        if (combos > MAX_COMBINATIONS) {
            for (int i = 0; i < lines.size(); i++) {
                LineRef l = lines.get(i);
                options.get(i).stream().map(id -> find(valid, id))
                        .min(Comparator.comparingLong(q -> landedUnit(q, q.line(l.id()))))
                        .ifPresent(q -> best.put(l.id(), q.sellerId()));
            }
        } else {
            long[] bestTotal = {Long.MAX_VALUE};
            walk(0, lines, options, valid, new LinkedHashMap<>(), best, bestTotal);
        }
        return new Split(best, assignmentTotal(lines, valid, best));
    }

    private static void walk(int i, List<LineRef> lines, List<List<String>> options, List<Quote> valid,
                             Map<String, String> current, Map<String, String> best, long[] bestTotal) {
        if (i == lines.size()) {
            long total = assignmentTotal(lines, valid, current);
            if (total < bestTotal[0]) {
                bestTotal[0] = total;
                best.clear();
                best.putAll(current);
            }
            return;
        }
        if (options.get(i).isEmpty()) {
            walk(i + 1, lines, options, valid, current, best, bestTotal);
            return;
        }
        String lineId = lines.get(i).id();
        for (String seller : options.get(i)) {
            current.put(lineId, seller);
            walk(i + 1, lines, options, valid, current, best, bestTotal);
        }
        current.remove(lineId);
    }

    /** Default plan for a mode: the best whole bid ("Total") or the cheapest per-line split ("PerItem"). */
    public static List<Rfq.PlanLine> defaultPlan(List<LineRef> lines, List<Quote> quotes, String mode) {
        Map<String, String> assignment = new LinkedHashMap<>();
        if ("Total".equals(mode)) {
            WholeOption whole = bestWhole(lines, quotes);
            if (whole != null) {
                lines.forEach(l -> assignment.put(l.id(), whole.sellerId()));
            }
        } else {
            Split split = bestSplit(lines, quotes);
            if (split != null) {
                assignment.putAll(split.assignment());
            }
        }
        List<Rfq.PlanLine> plan = new ArrayList<>();
        for (LineRef l : lines) {
            String seller = assignment.get(l.id());
            if (seller == null) {
                continue;
            }
            QuoteLine ql = find(quotes, seller).line(l.id());
            plan.add(new Rfq.PlanLine(l.id(), seller, l.quantity().min(ql == null ? l.quantity() : ql.quantity()),
                    null));
        }
        return plan;
    }

    // ------------------------------------------------------------------ future orders of a plan

    public record PlanOrderLine(String rfqLineId, QuoteLine bidLine, BigDecimal quantity, long value,
                                String mappedProductId) {
    }

    public record PlanOrder(String sellerId, List<PlanOrderLine> lines, long goods, long delivery) {
        public long net() {
            return goods + delivery;
        }

        public long gross() {
            return net() + Cents.vat(net(), VAT_RATE);
        }
    }

    /** One future order per seller; delivery re-quoted for its lines unless {@code deliveryOverride} has a price. */
    public static List<PlanOrder> planOrders(List<LineRef> lines, List<Quote> quotes, List<Rfq.PlanLine> plan,
                                             Map<String, Long> deliveryOverride) {
        Map<String, List<PlanOrderLine>> bySeller = new LinkedHashMap<>();
        Map<String, LineRef> lineById = lines.stream().collect(Collectors.toMap(LineRef::id, Function.identity()));
        for (Rfq.PlanLine entry : plan) {
            Quote q = find(quotes, entry.sellerId());
            QuoteLine ql = q == null ? null : q.line(entry.rfqLineId());
            if (!lineById.containsKey(entry.rfqLineId()) || ql == null) {
                continue;
            }
            bySeller.computeIfAbsent(entry.sellerId(), k -> new ArrayList<>()).add(new PlanOrderLine(
                    entry.rfqLineId(), ql, entry.quantity(), Cents.times(ql.unitPrice(), entry.quantity()),
                    entry.mappedProductId()));
        }
        List<PlanOrder> orders = new ArrayList<>();
        for (var e : bySeller.entrySet()) {
            Quote q = find(quotes, e.getKey());
            long goods = e.getValue().stream().mapToLong(PlanOrderLine::value).sum();
            Set<String> ids = e.getValue().stream().map(PlanOrderLine::rfqLineId).collect(Collectors.toSet());
            long delivery = deliveryOverride != null && deliveryOverride.containsKey(e.getKey())
                    ? deliveryOverride.get(e.getKey()) : delivery(q, ids);
            orders.add(new PlanOrder(e.getKey(), e.getValue(), goods, delivery));
        }
        orders.sort(Comparator.comparingInt((PlanOrder o) -> -o.lines().size()));
        return orders;
    }

    static Quote find(List<Quote> quotes, String sellerId) {
        return quotes.stream().filter(q -> q.sellerId().equals(sellerId)).findFirst().orElse(null);
    }

    static BigDecimal pct(double v) {
        return BigDecimal.valueOf(v).setScale(1, RoundingMode.HALF_UP);
    }
}
