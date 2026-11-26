package com.marianciuc.nexifly.analytics.service;

import com.marianciuc.nexifly.analytics.kpi.KpiMath;
import com.marianciuc.nexifly.analytics.kpi.SellerReliability;
import com.marianciuc.nexifly.analytics.query.FactsDao;
import com.marianciuc.nexifly.analytics.query.LineRow;
import com.marianciuc.nexifly.analytics.query.OrderRow;
import com.marianciuc.nexifly.analytics.web.Dto;
import com.marianciuc.nexifly.commons.error.ValidationException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** Seller analytics: profit (note 35 §8), ABC/XYZ (note 13 §3.2), scorecard S_s (note 36 §3), sales trend. */
@Service
public class SellerAnalyticsService {

    static final int SCORE_WINDOW_DAYS = 90;
    static final int ABC_WINDOW_DAYS = 90;
    static final int ABC_MIN_HISTORY_DAYS = 90;
    static final int WEEKS = 13;

    private final FactsDao facts;
    private final Clock clock;

    public SellerAnalyticsService(FactsDao facts, Clock clock) {
        this.facts = facts;
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------- profit

    public Dto.ProfitReport profit(UUID seller, String period) {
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
        List<OrderRow> current = counted(facts.ordersBySeller(seller, from, now));
        List<OrderRow> previous = counted(facts.ordersBySeller(seller, prevFrom, from));
        Totals cur = Totals.of(current);
        Totals prev = Totals.of(previous);

        Map<UUID, List<LineRow>> linesByOrder = facts.lines(current.stream().map(OrderRow::orderId).toList()).stream()
                .collect(Collectors.groupingBy(LineRow::orderId, LinkedHashMap::new, Collectors.toList()));
        Map<UUID, String> names = facts.companyNames();
        List<Dto.ProfitOrderRow> rows = current.stream()
                .sorted(Comparator.comparing(OrderRow::submittedAt).reversed())
                .map(o -> new Dto.ProfitOrderRow(o.orderId().toString(), BuyerAnalyticsService.numberOf(o),
                        BuyerAnalyticsService.sellerName(o.buyerId(), names), o.submittedAt().toString(),
                        orderProfit(o, linesByOrder.getOrDefault(o.orderId(), List.of()))))
                .toList();

        double margin = cur.marginPct();
        return new Dto.ProfitReport(p,
                KpiMath.moneyText(cur.revenue), KpiMath.moneyText(cur.cogs), KpiMath.moneyText(cur.commission),
                KpiMath.moneyText(cur.profit()), margin,
                orZero(KpiMath.deltaPct(cur.revenue, prev.revenue)),
                orZero(KpiMath.deltaPct(cur.profit(), prev.profit())),
                prev.revenue.signum() == 0 ? 0 : KpiMath.round1(margin - prev.marginPct()),
                cur.revenue.signum() == 0 ? 0 : KpiMath.round1(cur.commission.multiply(BigDecimal.valueOf(100))
                        .divide(cur.revenue, 6, RoundingMode.HALF_UP).doubleValue()),
                trend(current, previous, from, now, length),
                rows);
    }

    /** Up to 30 buckets; the previous window is aligned bucket by bucket. */
    private List<Dto.ProfitTrendPoint> trend(List<OrderRow> current, List<OrderRow> previous, Instant from, Instant to,
                                             Duration length) {
        long days = Math.max(1, length.toDays());
        int points = (int) Math.min(days, 30);
        long bucketMillis = Math.max(1, length.toMillis() / points);
        double[] cur = new double[points];
        double[] prev = new double[points];
        for (OrderRow o : current) {
            int i = (int) Math.min(points - 1, (o.submittedAt().toEpochMilli() - from.toEpochMilli()) / bucketMillis);
            cur[Math.max(0, i)] += Totals.profitOf(o).doubleValue();
        }
        Instant prevFrom = from.minus(length);
        for (OrderRow o : previous) {
            int i = (int) Math.min(points - 1, (o.submittedAt().toEpochMilli() - prevFrom.toEpochMilli()) / bucketMillis);
            prev[Math.max(0, i)] += Totals.profitOf(o).doubleValue();
        }
        List<Dto.ProfitTrendPoint> trend = new ArrayList<>(points);
        for (int i = 0; i < points; i++) {
            LocalDate label = LocalDate.ofInstant(from.plusMillis(bucketMillis * i), clock.getZone());
            trend.add(new Dto.ProfitTrendPoint(label.toString(), Math.round(cur[i] * 100) / 100.0,
                    Math.round(prev[i] * 100) / 100.0));
        }
        return trend;
    }

    /** Line rows: projected COGS per line when known, else the order COGS and commission split by line revenue. */
    static Dto.OrderProfit orderProfit(OrderRow o, List<LineRow> lines) {
        BigDecimal revenue = KpiMath.nz(o.goodsNet());
        BigDecimal cogs = KpiMath.nz(o.cogsNet());
        BigDecimal commission = KpiMath.nz(o.commissionNet());
        BigDecimal profit = revenue.subtract(cogs).subtract(commission);
        BigDecimal linesTotal = lines.stream().map(l -> KpiMath.nz(l.lineNet())).reduce(BigDecimal.ZERO, BigDecimal::add);
        List<Dto.ProfitRow> rows = new ArrayList<>();
        double quantity = 0;
        for (LineRow l : lines) {
            BigDecimal lineRevenue = KpiMath.nz(l.lineNet());
            BigDecimal share = linesTotal.signum() == 0 ? BigDecimal.ZERO
                    : lineRevenue.divide(linesTotal, 10, RoundingMode.HALF_UP);
            BigDecimal lineCogs = l.cogsNet() != null ? l.cogsNet() : cogs.multiply(share);
            BigDecimal lineCommission = commission.multiply(share);
            BigDecimal qty = KpiMath.nz(l.quantity());
            BigDecimal unitCost = qty.signum() == 0 ? BigDecimal.ZERO : lineCogs.divide(qty, 2, RoundingMode.HALF_UP);
            rows.add(new Dto.ProfitRow(l.lineKey(), l.productName() == null ? l.itemKey() : l.productName(), "",
                    qty.doubleValue(), l.unit() == null ? "szt." : l.unit(), KpiMath.moneyText(lineRevenue),
                    KpiMath.moneyText(unitCost), KpiMath.moneyText(lineCogs), KpiMath.moneyText(lineCommission),
                    KpiMath.moneyText(lineRevenue.subtract(lineCogs).subtract(lineCommission)), false));
            quantity += qty.doubleValue();
        }
        double margin = revenue.signum() == 0 ? 0 : KpiMath.round1(profit.multiply(BigDecimal.valueOf(100))
                .divide(revenue, 6, RoundingMode.HALF_UP).doubleValue());
        return new Dto.OrderProfit(KpiMath.moneyText(revenue), KpiMath.moneyText(cogs), KpiMath.moneyText(commission),
                KpiMath.moneyText(profit), margin, null, rows, quantity);
    }

    private static List<OrderRow> counted(List<OrderRow> orders) {
        return orders.stream().filter(o -> !o.cancelled() && o.goodsNet() != null && o.submittedAt() != null).toList();
    }

    private static double orZero(Double value) {
        return value == null ? 0 : value;
    }

    /** Σ revenue, COGS, commission; profit = revenue − COGS − commission (note 35 §8). */
    record Totals(BigDecimal revenue, BigDecimal cogs, BigDecimal commission) {

        static Totals of(List<OrderRow> orders) {
            BigDecimal r = BigDecimal.ZERO;
            BigDecimal c = BigDecimal.ZERO;
            BigDecimal k = BigDecimal.ZERO;
            for (OrderRow o : orders) {
                r = r.add(KpiMath.nz(o.goodsNet()));
                c = c.add(KpiMath.nz(o.cogsNet()));
                k = k.add(KpiMath.nz(o.commissionNet()));
            }
            return new Totals(r, c, k);
        }

        static BigDecimal profitOf(OrderRow o) {
            return KpiMath.nz(o.goodsNet()).subtract(KpiMath.nz(o.cogsNet())).subtract(KpiMath.nz(o.commissionNet()));
        }

        BigDecimal profit() {
            return revenue.subtract(cogs).subtract(commission);
        }

        double marginPct() {
            return revenue.signum() == 0 ? 0 : KpiMath.round1(profit().multiply(BigDecimal.valueOf(100))
                    .divide(revenue, 6, RoundingMode.HALF_UP).doubleValue());
        }
    }

    // ------------------------------------------------------------------------------------------- ABC/XYZ

    public Dto.AbcXyzReport abcXyz(UUID seller) {
        Instant now = clock.instant();
        Instant first = facts.firstSellerOrder(seller);
        int historyDays = first == null ? 0 : (int) Math.max(0, ChronoUnit.DAYS.between(first, now));
        if (historyDays < ABC_MIN_HISTORY_DAYS) {
            return new Dto.AbcXyzReport(historyDays, List.of());
        }
        Instant from = now.minus(Duration.ofDays(ABC_WINDOW_DAYS));
        List<OrderRow> orders = counted(facts.ordersBySeller(seller, from, now));
        Map<UUID, Instant> placed = new HashMap<>();
        orders.forEach(o -> placed.put(o.orderId(), o.submittedAt()));
        List<LineRow> lines = facts.lines(placed.keySet());
        return new Dto.AbcXyzReport(historyDays, classify(lines, placed, now));
    }

    /** Visible for tests: ABC by revenue share, XYZ by CV of weekly quantity over 13 weeks. */
    static List<Dto.AbcProduct> classify(List<LineRow> lines, Map<UUID, Instant> placed, Instant now) {
        record Item(String key, String name, BigDecimal revenue, double[] weekly) {
        }
        Map<String, Item> items = new LinkedHashMap<>();
        for (LineRow l : lines) {
            String key = l.itemKey();
            if (key == null) {
                continue;
            }
            Item item = items.computeIfAbsent(key, k -> new Item(k, l.productName() == null ? k : l.productName(),
                    BigDecimal.ZERO, new double[WEEKS]));
            Item updated = new Item(item.key(), item.name(), item.revenue().add(KpiMath.nz(l.lineNet())), item.weekly());
            Instant at = placed.get(l.orderId());
            if (at != null) {
                int week = (int) (ChronoUnit.DAYS.between(at, now) / 7);
                if (week >= 0 && week < WEEKS) {
                    updated.weekly()[WEEKS - 1 - week] += KpiMath.nz(l.quantity()).doubleValue();
                }
            }
            items.put(key, updated);
        }
        List<Item> sorted = items.values().stream()
                .sorted(Comparator.comparing(Item::revenue).reversed()).toList();
        List<KpiMath.Abc> abc = KpiMath.abc(sorted.stream().map(Item::revenue).toList());
        List<Dto.AbcProduct> products = new ArrayList<>(sorted.size());
        for (int i = 0; i < sorted.size(); i++) {
            Item item = sorted.get(i);
            Double cv = KpiMath.coefficientOfVariation(item.weekly());
            products.add(new Dto.AbcProduct(item.key(), item.name(), abc.get(i).name(), KpiMath.xyz(cv).name(),
                    KpiMath.moneyText(item.revenue()), cv == null ? 0 : Math.round(cv * 100)));
        }
        return products;
    }

    // ------------------------------------------------------------------------------------------- scorecard

    public Dto.SellerScorecard scorecard(UUID seller) {
        Instant now = clock.instant();
        List<OrderRow> window = facts.ordersBySeller(seller, now.minus(Duration.ofDays(SCORE_WINDOW_DAYS)), now);
        SellerReliability r = SellerReliability.of(window);
        double otifValue = r.otif() == null ? 0 : r.otif();
        double ready = r.readyOnTime() == null ? 1 : r.readyOnTime();
        double otifComponent = r.otif() == null ? 0
                : KpiMath.round1((KpiMath.W_OTIF * otifValue + KpiMath.W_READY * ready) / (KpiMath.W_OTIF + KpiMath.W_READY) * 100);
        List<Dto.ScoreComponent> components = List.of(
                new Dto.ScoreComponent("otif", KpiMath.round1(otifValue * 100), KpiMath.W_OTIF + KpiMath.W_READY,
                        otifComponent, r.otifHits(), r.otifTotal(), null),
                new Dto.ScoreComponent("disputes", KpiMath.round1(r.disputeRate() * 100), KpiMath.W_DISPUTE,
                        KpiMath.round1((1 - r.disputeRate()) * 100), r.disputes(), r.orders(), r.accepted()),
                new Dto.ScoreComponent("cancellations", KpiMath.round1(r.cancelRate() * 100), KpiMath.W_CANCEL,
                        KpiMath.round1((1 - r.cancelRate()) * 100), r.cancels(), r.orders(), null));

        List<Dto.ProfitTrendPoint> history = new ArrayList<>();
        for (YearMonth month : Months.last(6, clock)) {
            Instant end = Months.end(month, clock.getZone());
            if (end.isAfter(now)) {
                end = now;
            }
            Map<UUID, List<OrderRow>> bySeller = facts.ordersSubmitted(end.minus(Duration.ofDays(SCORE_WINDOW_DAYS)), end)
                    .stream().filter(o -> o.sellerId() != null)
                    .collect(Collectors.groupingBy(OrderRow::sellerId));
            List<OrderRow> own = bySeller.getOrDefault(seller, List.of());
            double current = own.isEmpty() ? 0 : SellerReliability.of(own).rankingValue();
            double platform = bySeller.values().stream().mapToDouble(l -> SellerReliability.of(l).rankingValue())
                    .average().orElse(0);
            history.add(new Dto.ProfitTrendPoint(month.toString(), KpiMath.round1(current), KpiMath.round1(platform)));
        }
        return new Dto.SellerScorecard(r.score(), r.orders(), SCORE_WINDOW_DAYS, components, history);
    }

    // ------------------------------------------------------------------------------------------- sales

    public List<Dto.SalesTrendPoint> sales(UUID seller, int months) {
        if (months < 1 || months > 24) {
            throw new ValidationException("ANALYTICS_INVALID_PERIOD", "months must be 1..24");
        }
        List<Dto.SalesTrendPoint> points = new ArrayList<>();
        for (YearMonth month : Months.last(months, clock)) {
            BigDecimal net = counted(facts.ordersBySeller(seller, Months.start(month, clock.getZone()),
                    Months.end(month, clock.getZone()))).stream().map(o -> KpiMath.nz(o.goodsNet()))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            points.add(new Dto.SalesTrendPoint(month.toString(), KpiMath.money(net).doubleValue()));
        }
        return points;
    }
}
