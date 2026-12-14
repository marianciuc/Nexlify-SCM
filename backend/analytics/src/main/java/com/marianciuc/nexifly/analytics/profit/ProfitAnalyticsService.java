package com.marianciuc.nexifly.analytics.profit;

import com.marianciuc.nexifly.analytics.kpi.KpiMath;
import com.marianciuc.nexifly.analytics.query.FactsDao;
import com.marianciuc.nexifly.analytics.web.Dto;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Profit KPIs read from the marts {@code profit_facts} and {@code platform_revenue_facts} (note 35 §8-§9). */
@Service
public class ProfitAnalyticsService {

    /** Warn margin of the markup rules (note 35 §3.2 default {@code warn_margin_pct}). */
    static final BigDecimal WARN_MARGIN_PCT = BigDecimal.TEN;
    static final int MAX_RANGE_DAYS = 400;

    private final NamedParameterJdbcTemplate jdbc;
    private final FactsDao facts;
    private final Clock clock;

    public ProfitAnalyticsService(NamedParameterJdbcTemplate jdbc, FactsDao facts, Clock clock) {
        this.jdbc = jdbc;
        this.facts = facts;
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------- seller report

    /** SCR-222 {@code ProfitReport}: windows by placement time, cancelled orders excluded. */
    public Dto.ProfitReport sellerReport(UUID seller, String period) {
        String p = period == null ? "30d" : period.trim();
        Instant now = clock.instant();
        Instant from = switch (p) {
            case "30d" -> now.minus(Duration.ofDays(30));
            case "90d" -> now.minus(Duration.ofDays(90));
            case "month" -> LocalDate.now(clock).withDayOfMonth(1).atStartOfDay(clock.getZone()).toInstant();
            default -> throw new ValidationException("ANALYTICS_INVALID_PERIOD", "period must be one of 30d, 90d, month");
        };
        Duration length = Duration.between(from, now);
        Instant prevFrom = from.minus(length);
        List<OrderProfit> current = orders("h.seller_company_id = :seller AND h.placed_at >= :from AND h.placed_at < :to",
                new MapSqlParameterSource("seller", seller).addValue("from", ts(from)).addValue("to", ts(now)));
        List<OrderProfit> previous = orders("h.seller_company_id = :seller AND h.placed_at >= :from AND h.placed_at < :to",
                new MapSqlParameterSource("seller", seller).addValue("from", ts(prevFrom)).addValue("to", ts(from)));
        Sum cur = Sum.of(current);
        Sum prev = Sum.of(previous);
        Map<UUID, String> names = facts.companyNames();
        List<Dto.ProfitOrderRow> rows = current.stream()
                .sorted(Comparator.comparing(OrderProfit::placedAt).reversed())
                .map(o -> new Dto.ProfitOrderRow(o.orderId().toString(), o.number() == null ? o.orderId().toString() : o.number(),
                        o.buyer() == null ? "—" : names.getOrDefault(o.buyer(), o.buyer().toString()),
                        o.placedAt().toString(), o.toDto()))
                .toList();
        double margin = cur.marginPct();
        return new Dto.ProfitReport(p, KpiMath.moneyText(cur.revenue), KpiMath.moneyText(cur.cogs()),
                KpiMath.moneyText(cur.commission), KpiMath.moneyText(cur.profit()), margin,
                orZero(KpiMath.deltaPct(cur.revenue, prev.revenue)),
                orZero(KpiMath.deltaPct(cur.profit(), prev.profit())),
                prev.revenue.signum() == 0 ? 0 : KpiMath.round1(margin - prev.marginPct()),
                cur.revenue.signum() == 0 ? 0 : KpiMath.round1(pct(cur.commission, cur.revenue)),
                trend(current, previous, from, length), rows);
    }

    private List<Dto.ProfitTrendPoint> trend(List<OrderProfit> current, List<OrderProfit> previous, Instant from,
                                             Duration length) {
        int points = (int) Math.min(Math.max(1, length.toDays()), 30);
        long bucket = Math.max(1, length.toMillis() / points);
        double[] cur = new double[points];
        double[] prev = new double[points];
        Instant prevFrom = from.minus(length);
        for (OrderProfit o : current) {
            cur[bucket(o.placedAt(), from, bucket, points)] += o.profit().doubleValue();
        }
        for (OrderProfit o : previous) {
            prev[bucket(o.placedAt(), prevFrom, bucket, points)] += o.profit().doubleValue();
        }
        List<Dto.ProfitTrendPoint> trend = new ArrayList<>(points);
        for (int i = 0; i < points; i++) {
            trend.add(new Dto.ProfitTrendPoint(LocalDate.ofInstant(from.plusMillis(bucket * i), clock.getZone()).toString(),
                    Math.round(cur[i] * 100) / 100.0, Math.round(prev[i] * 100) / 100.0));
        }
        return trend;
    }

    private static int bucket(Instant at, Instant from, long bucket, int points) {
        return (int) Math.max(0, Math.min(points - 1, (at.toEpochMilli() - from.toEpochMilli()) / bucket));
    }

    // ------------------------------------------------------------------------------------------- one order

    /** {@code GET /analytics/profit/orders/{id}}: own seller only, unless {@code anySeller} (platform finance). */
    public Dto.OrderProfit order(UUID orderId, UUID seller, boolean anySeller) {
        List<OrderProfit> found = orders("h.order_id = :id", new MapSqlParameterSource("id", orderId));
        if (found.isEmpty() || (!anySeller && !found.getFirst().seller().equals(seller))) {
            throw new NotFoundException("ORDER_PROFIT_NOT_FOUND", "No profit facts for order " + orderId);
        }
        return found.getFirst().toDto();
    }

    // ------------------------------------------------------------------------------------------- seller breakdown

    public Dto.SellerProfitBreakdown sellerBreakdown(UUID seller, String fromText, String toText, String groupBy) {
        DateRange range = range(fromText, toText);
        String group = groupBy == null || groupBy.isBlank() ? "offer" : groupBy.trim().toLowerCase(java.util.Locale.ROOT);
        Function<Line, String> key = switch (group) {
            case "offer" -> l -> l.offerId() == null ? "line-" + l.no() : l.offerId();
            case "category" -> l -> l.categoryId() == null ? "uncategorised" : l.categoryId();
            case "buyer" -> l -> l.buyer() == null ? "unknown" : l.buyer().toString();
            default -> throw new ValidationException("ANALYTICS_INVALID_GROUP", "groupBy must be one of offer, category, buyer");
        };
        List<OrderProfit> orders = orders("h.seller_company_id = :seller AND h.order_date BETWEEN :from AND :to",
                new MapSqlParameterSource("seller", seller).addValue("from", range.from()).addValue("to", range.to()));
        Map<UUID, String> names = "buyer".equals(group) ? facts.companyNames() : Map.of();
        Map<String, List<Line>> groups = new LinkedHashMap<>();
        List<Line> all = orders.stream().flatMap(o -> o.lines().stream()).toList();
        all.forEach(l -> groups.computeIfAbsent(key.apply(l), k -> new ArrayList<>()).add(l));
        List<Dto.ProfitGroupRow> rows = new ArrayList<>();
        groups.forEach((k, lines) -> {
            Line first = lines.getFirst();
            String label = switch (group) {
                case "offer" -> first.productName() == null ? k : first.productName();
                case "buyer" -> first.buyer() == null ? "—" : names.getOrDefault(first.buyer(), k);
                default -> k;
            };
            BigDecimal revenue = sum(lines, Line::goods);
            BigDecimal cogs = sum(lines, Line::cogs);
            BigDecimal commission = sum(lines, Line::commission);
            BigDecimal profit = revenue.subtract(cogs).subtract(commission);
            rows.add(new Dto.ProfitGroupRow(k, label, (int) lines.stream().map(Line::orderId).distinct().count(),
                    sum(lines, Line::qty).doubleValue(), KpiMath.moneyText(revenue), KpiMath.moneyText(cogs),
                    KpiMath.moneyText(commission), KpiMath.moneyText(profit),
                    KpiMath.round1(pct(revenue.subtract(cogs), revenue)), KpiMath.round1(pct(profit, revenue))));
        });
        rows.sort(Comparator.comparing((Dto.ProfitGroupRow r) -> new BigDecimal(r.profit())).reversed());

        BigDecimal revenue = sum(all, Line::goods);
        BigDecimal cogs = sum(all, Line::cogs);
        BigDecimal commission = sum(all, Line::commission);
        BigDecimal profit = revenue.subtract(cogs).subtract(commission);
        List<Line> costed = all.stream().filter(l -> l.cogsActual() != null || l.cogsEstimate() != null).toList();
        long belowWarn = costed.stream().filter(l -> l.goods().signum() > 0
                && pctDecimal(l.goods().subtract(l.cogs()), l.goods()).compareTo(WARN_MARGIN_PCT) < 0).count();
        List<Line> compared = all.stream().filter(l -> l.cogsActual() != null && l.cogsEstimate() != null
                && l.cogsActual().signum() != 0).toList();
        Double estimateError = compared.isEmpty() ? null : KpiMath.round1(compared.stream()
                .mapToDouble(l -> l.cogsActual().subtract(l.cogsEstimate()).abs()
                        .divide(l.cogsActual().abs(), 6, RoundingMode.HALF_UP).doubleValue() * 100).average().orElse(0));
        return new Dto.SellerProfitBreakdown(range.from().toString(), range.to().toString(), group, orders.size(),
                all.size(), (int) all.stream().filter(l -> l.cogsActual() != null).count(), KpiMath.moneyText(revenue),
                KpiMath.moneyText(cogs), KpiMath.moneyText(sum(all, Line::cogsAdjustment)), KpiMath.moneyText(commission),
                KpiMath.moneyText(profit), KpiMath.round1(pct(revenue.subtract(cogs), revenue)),
                KpiMath.round1(pct(profit, revenue)),
                costed.isEmpty() ? null : KpiMath.round1(belowWarn * 100.0 / costed.size()), estimateError, rows);
    }

    // ------------------------------------------------------------------------------------------- platform

    public Dto.PlatformRevenueReport platform(String fromText, String toText) {
        DateRange range = range(fromText, toText);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT order_date, goods_net, delivery_price_net, commission_net, delivery_alloc_cost, logistics_margin,
                       completed_at
                FROM platform_revenue_facts
                WHERE order_date BETWEEN :from AND :to AND cancelled_at IS NULL
                """, new MapSqlParameterSource("from", range.from()).addValue("to", range.to()));
        BigDecimal goods = BigDecimal.ZERO;
        BigDecimal delivery = BigDecimal.ZERO;
        BigDecimal commission = BigDecimal.ZERO;
        BigDecimal deliveryPlanned = BigDecimal.ZERO;
        BigDecimal alloc = BigDecimal.ZERO;
        BigDecimal margin = BigDecimal.ZERO;
        BigDecimal closedGmv = BigDecimal.ZERO;
        BigDecimal closedRevenue = BigDecimal.ZERO;
        int planned = 0;
        int completed = 0;
        Map<YearMonth, BigDecimal[]> months = new TreeMap<>();
        for (Map<String, Object> r : rows) {
            BigDecimal g = (BigDecimal) r.get("goods_net");
            BigDecimal d = (BigDecimal) r.get("delivery_price_net");
            BigDecimal c = (BigDecimal) r.get("commission_net");
            BigDecimal a = (BigDecimal) r.get("delivery_alloc_cost");
            BigDecimal m = (BigDecimal) r.get("logistics_margin");
            goods = goods.add(g);
            delivery = delivery.add(d);
            commission = commission.add(c);
            if (a != null) {
                planned++;
                deliveryPlanned = deliveryPlanned.add(d);
                alloc = alloc.add(a);
                margin = margin.add(m);
            }
            if (r.get("completed_at") != null) {
                completed++;
                closedGmv = closedGmv.add(g).add(d);
                closedRevenue = closedRevenue.add(c).add(m == null ? BigDecimal.ZERO : m);
            }
            YearMonth month = YearMonth.from(((java.sql.Date) r.get("order_date")).toLocalDate());
            BigDecimal[] acc = months.computeIfAbsent(month, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
            acc[0] = acc[0].add(c);
            acc[1] = acc[1].add(m == null ? BigDecimal.ZERO : m);
        }
        BigDecimal gmv = goods.add(delivery);
        BigDecimal revenue = commission.add(margin);
        List<Dto.PlatformRevenueMonth> monthly = new ArrayList<>();
        for (YearMonth ym = YearMonth.from(range.from()); !ym.isAfter(YearMonth.from(range.to())); ym = ym.plusMonths(1)) {
            BigDecimal[] acc = months.getOrDefault(ym, new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
            monthly.add(new Dto.PlatformRevenueMonth(ym.toString(), KpiMath.money(acc[0]).doubleValue(),
                    KpiMath.money(acc[1]).doubleValue(), 0));
        }
        return new Dto.PlatformRevenueReport(range.from().toString(), range.to().toString(), rows.size(), planned, completed,
                KpiMath.moneyText(goods), KpiMath.moneyText(delivery), KpiMath.moneyText(gmv), KpiMath.moneyText(commission),
                KpiMath.moneyText(deliveryPlanned), KpiMath.moneyText(alloc), KpiMath.moneyText(margin),
                planned == 0 ? null : KpiMath.round1(pct(margin, deliveryPlanned)), KpiMath.moneyText(revenue),
                round2(pct(revenue, gmv)),
                KpiMath.moneyText(closedGmv), KpiMath.moneyText(closedRevenue),
                completed == 0 ? null : round2(pct(closedRevenue, closedGmv)), monthly);
    }

    // ------------------------------------------------------------------------------------------- loading

    private List<OrderProfit> orders(String where, MapSqlParameterSource params) {
        List<OrderProfit> headers = jdbc.query("""
                SELECT h.order_id, h.order_number, h.seller_company_id, h.buyer_company_id, h.placed_at, h.goods_net,
                       h.commission_net
                FROM platform_revenue_facts h
                WHERE h.cancelled_at IS NULL AND
                """ + where, params, (rs, i) -> new OrderProfit(rs.getObject("order_id", UUID.class),
                rs.getString("order_number"), rs.getObject("seller_company_id", UUID.class),
                rs.getObject("buyer_company_id", UUID.class), rs.getTimestamp("placed_at").toInstant(),
                rs.getBigDecimal("goods_net"), rs.getBigDecimal("commission_net"), new ArrayList<>()));
        if (headers.isEmpty()) {
            return headers;
        }
        Map<UUID, OrderProfit> byId = headers.stream().collect(Collectors.toMap(OrderProfit::orderId, o -> o));
        for (Line l : lines(byId.keySet())) {
            byId.get(l.orderId()).lines().add(l);
        }
        return headers;
    }

    private List<Line> lines(Collection<UUID> orderIds) {
        return jdbc.query("""
                SELECT order_id, line_no, buyer_company_id, offer_id, category_id, product_name, unit, qty, goods_net,
                       cogs_estimate, cogs_actual, cogs_adjustment, commission_net, batches
                FROM profit_facts WHERE order_id IN (:ids) ORDER BY order_id, line_no
                """, new MapSqlParameterSource("ids", orderIds), (rs, i) -> new Line(rs.getObject("order_id", UUID.class),
                rs.getInt("line_no"), rs.getObject("buyer_company_id", UUID.class), rs.getString("offer_id"),
                rs.getString("category_id"), rs.getString("product_name"), rs.getString("unit"), rs.getBigDecimal("qty"),
                rs.getBigDecimal("goods_net"), rs.getBigDecimal("cogs_estimate"), rs.getBigDecimal("cogs_actual"),
                rs.getBigDecimal("cogs_adjustment"), rs.getBigDecimal("commission_net"), rs.getString("batches")));
    }

    record Line(UUID orderId, int no, UUID buyer, String offerId, String categoryId, String productName, String unit,
                BigDecimal qty, BigDecimal goods, BigDecimal cogsEstimate, BigDecimal cogsActual, BigDecimal cogsAdjustment,
                BigDecimal commission, String batches) {

        /** Actual COGS when picked, else the estimate (note 35 §7 "оценка и факт"), plus PZK corrections. */
        BigDecimal cogs() {
            BigDecimal base = cogsActual != null ? cogsActual : cogsEstimate != null ? cogsEstimate : BigDecimal.ZERO;
            return base.add(cogsAdjustment);
        }

        BigDecimal profit() {
            return goods.subtract(cogs()).subtract(commission);
        }
    }

    record OrderProfit(UUID orderId, String number, UUID seller, UUID buyer, Instant placedAt, BigDecimal headerGoods,
                       BigDecimal headerCommission, List<Line> lines) {

        BigDecimal revenue() {
            return lines.isEmpty() ? headerGoods : sum(lines, Line::goods);
        }

        BigDecimal cogs() {
            return sum(lines, Line::cogs);
        }

        BigDecimal commission() {
            return lines.isEmpty() ? headerCommission : sum(lines, Line::commission);
        }

        BigDecimal profit() {
            return revenue().subtract(cogs()).subtract(commission());
        }

        Dto.OrderProfit toDto() {
            BigDecimal revenue = revenue();
            BigDecimal profit = profit();
            BigDecimal adjustment = sum(lines, Line::cogsAdjustment);
            List<Dto.ProfitRow> rows = lines.stream().map(l -> {
                BigDecimal unitCost = l.qty().signum() == 0 ? BigDecimal.ZERO
                        : l.cogs().divide(l.qty(), 2, RoundingMode.HALF_UP);
                return new Dto.ProfitRow(l.offerId() == null ? "line-" + l.no() : l.offerId() + "#" + l.no(),
                        l.productName() == null ? String.valueOf(l.offerId()) : l.productName(),
                        l.batches() == null ? "" : l.batches(), l.qty().doubleValue(), l.unit() == null ? "szt." : l.unit(),
                        KpiMath.moneyText(l.goods()), KpiMath.moneyText(unitCost), KpiMath.moneyText(l.cogs()),
                        KpiMath.moneyText(l.commission()), KpiMath.moneyText(l.profit()), l.cogsAdjustment().signum() != 0);
            }).toList();
            return new Dto.OrderProfit(KpiMath.moneyText(revenue), KpiMath.moneyText(cogs()),
                    KpiMath.moneyText(commission()), KpiMath.moneyText(profit), KpiMath.round1(pct(profit, revenue)),
                    adjustment.signum() == 0 ? null : KpiMath.round1(pct(profit.add(adjustment), revenue)), rows,
                    sum(lines, Line::qty).doubleValue());
        }
    }

    record Sum(BigDecimal revenue, BigDecimal cogsTotal, BigDecimal commission) {

        static Sum of(List<OrderProfit> orders) {
            return new Sum(orders.stream().map(OrderProfit::revenue).reduce(BigDecimal.ZERO, BigDecimal::add),
                    orders.stream().map(OrderProfit::cogs).reduce(BigDecimal.ZERO, BigDecimal::add),
                    orders.stream().map(OrderProfit::commission).reduce(BigDecimal.ZERO, BigDecimal::add));
        }

        BigDecimal cogs() {
            return cogsTotal;
        }

        BigDecimal profit() {
            return revenue.subtract(cogsTotal).subtract(commission);
        }

        double marginPct() {
            return revenue.signum() == 0 ? 0 : KpiMath.round1(pct(profit(), revenue));
        }
    }

    record DateRange(LocalDate from, LocalDate to) {
    }

    private DateRange range(String fromText, String toText) {
        try {
            LocalDate to = toText == null || toText.isBlank() ? LocalDate.now(clock) : LocalDate.parse(toText.trim());
            LocalDate from = fromText == null || fromText.isBlank() ? to.minusDays(29) : LocalDate.parse(fromText.trim());
            if (from.isAfter(to) || from.plusDays(MAX_RANGE_DAYS).isBefore(to)) {
                throw new ValidationException("ANALYTICS_INVALID_RANGE", "from must be ≤ to and the range ≤ " + MAX_RANGE_DAYS + " days");
            }
            return new DateRange(from, to);
        } catch (DateTimeParseException e) {
            throw new ValidationException("ANALYTICS_INVALID_RANGE", "from/to must be ISO dates (YYYY-MM-DD)");
        }
    }

    private static <T> BigDecimal sum(Collection<T> items, Function<T, BigDecimal> f) {
        return items.stream().map(f).map(v -> v == null ? BigDecimal.ZERO : v).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal pctDecimal(BigDecimal part, BigDecimal whole) {
        return whole.signum() == 0 ? BigDecimal.ZERO : part.multiply(BigDecimal.valueOf(100)).divide(whole, 6, RoundingMode.HALF_UP);
    }

    static double pct(BigDecimal part, BigDecimal whole) {
        return pctDecimal(part, whole).doubleValue();
    }

    private static double round2(double value) {
        return Math.round(value * 100) / 100.0;
    }

    private static double orZero(Double value) {
        return value == null ? 0 : value;
    }

    private static Timestamp ts(Instant instant) {
        return Timestamp.from(instant);
    }
}
