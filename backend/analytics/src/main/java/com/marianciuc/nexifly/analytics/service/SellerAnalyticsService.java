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
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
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

/** Seller analytics (profit: profit.ProfitAnalyticsService): ABC/XYZ (note 13 §3.2), scorecard S_s (note 36 §3), sales trend. */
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

    private static List<OrderRow> counted(List<OrderRow> orders) {
        return orders.stream().filter(o -> !o.cancelled() && o.goodsNet() != null && o.submittedAt() != null).toList();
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
