package com.marianciuc.nexifly.analytics.service;

import com.marianciuc.nexifly.analytics.kpi.KpiMath;
import com.marianciuc.nexifly.analytics.kpi.SellerReliability;
import com.marianciuc.nexifly.analytics.query.FactsDao;
import com.marianciuc.nexifly.analytics.query.LineRow;
import com.marianciuc.nexifly.analytics.query.OrderRow;
import com.marianciuc.nexifly.analytics.web.Dto;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Platform-wide aggregates (SCR-700, SCR-726): no per-deal prices are exposed, only sums (note 13 §4). */
@Service
public class PlatformAnalyticsService {

    static final int TOP_CATEGORIES = 4;

    private final FactsDao facts;
    private final Clock clock;

    public PlatformAnalyticsService(FactsDao facts, Clock clock) {
        this.facts = facts;
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------- KPIs

    public Dto.PlatformKpis kpis(String period) {
        YearMonth month = Months.parse(period, clock);
        MonthKpis cur = monthKpis(month);
        MonthKpis prev = monthKpis(month.minusMonths(1));
        Double fillDelta = cur.fill == null || prev.fill == null ? null : KpiMath.round1((cur.fill - prev.fill) * 100);
        Double otifDelta = cur.otif == null || prev.otif == null ? null : KpiMath.round1((cur.otif - prev.otif) * 100);
        Double gmvDelta = cur.gmv == null ? null : KpiMath.deltaPct(cur.gmv, prev.gmv);
        boolean insufficient = cur.savings == null || cur.fill == null || cur.otif == null || cur.co2Tonnes == null
                || cur.kmSaved == null || cur.gmv == null;
        return new Dto.PlatformKpis(month.toString(),
                cur.savings == null ? null : KpiMath.moneyText(cur.savings), cur.savingsVsSoloPct,
                cur.fill == null ? null : KpiMath.round3(cur.fill), fillDelta,
                cur.otif == null ? null : KpiMath.round3(cur.otif), otifDelta,
                cur.deliveries, cur.co2Tonnes, cur.kmSaved,
                cur.gmv == null ? null : KpiMath.moneyText(cur.gmv), gmvDelta,
                cur.activeCompanies, cur.newCompanies, insufficient);
    }

    private record MonthKpis(BigDecimal savings, Double savingsVsSoloPct, Double fill, Double otif, int deliveries,
                             Double co2Tonnes, Double kmSaved, BigDecimal gmv, int activeCompanies,
                             int newCompanies) {
    }

    private MonthKpis monthKpis(YearMonth month) {
        ZoneId zone = clock.getZone();
        Instant from = Months.start(month, zone);
        Instant to = Months.end(month, zone);
        // orders delivered in the month: look back far enough to include orders submitted earlier
        List<OrderRow> recent = facts.ordersSubmitted(from.minus(Duration.ofDays(60)), to);
        List<OrderRow> deliveredInMonth = recent.stream()
                .filter(o -> !o.cancelled() && deliveredAt(o) != null
                        && !deliveredAt(o).isBefore(from) && deliveredAt(o).isBefore(to))
                .toList();
        List<OrderRow> submitted = recent.stream()
                .filter(o -> !o.cancelled() && !o.submittedAt().isBefore(from) && o.submittedAt().isBefore(to))
                .toList();

        // buyer savings Σ(C_solo − P_delivery) and savings vs solo (negative = cheaper)
        BigDecimal savings = null;
        BigDecimal solo = BigDecimal.ZERO;
        for (OrderRow o : deliveredInMonth) {
            BigDecimal s = BuyerAnalyticsService.savings(o);
            if (s != null) {
                savings = savings == null ? s : savings.add(s);
                solo = solo.add(o.soloCostNet());
            }
        }
        Double savingsPct = savings == null || solo.signum() == 0 ? null
                : -KpiMath.round1(savings.multiply(BigDecimal.valueOf(100)).divide(solo, 6, RoundingMode.HALF_UP).doubleValue());

        int otifTotal = 0;
        int otifHits = 0;
        for (OrderRow o : deliveredInMonth) {
            if (o.otifKnown()) {
                otifTotal++;
                otifHits += o.otif() ? 1 : 0;
            }
        }

        List<FactsDao.RunRow> runs = facts.planningRuns(month.atDay(1), month.plusMonths(1).atDay(1));
        Double fill = null;
        double fillSum = 0;
        int fillN = 0;
        Double co2 = null;
        Double km = null;
        for (FactsDao.RunRow r : runs) {
            BigDecimal f = r.fillFloor() != null ? r.fillFloor() : r.fillWeight();
            if (f != null) {
                fillSum += f.doubleValue();
                fillN++;
            }
            if (r.co2Solo() != null && r.co2Total() != null) {
                co2 = (co2 == null ? 0 : co2) + r.co2Solo().subtract(r.co2Total()).doubleValue();
            }
            if (r.kmSolo() != null && r.kmTotal() != null) {
                km = (km == null ? 0 : km) + r.kmSolo().subtract(r.kmTotal()).doubleValue();
            }
        }
        if (fillN > 0) {
            fill = fillSum / fillN;
        }

        BigDecimal gmv = submitted.isEmpty() ? null
                : submitted.stream().map(OrderRow::gmv).reduce(BigDecimal.ZERO, BigDecimal::add);
        Set<UUID> active = new HashSet<>();
        for (OrderRow o : submitted) {
            if (o.buyerId() != null) {
                active.add(o.buyerId());
            }
            if (o.sellerId() != null) {
                active.add(o.sellerId());
            }
        }
        return new MonthKpis(savings, savingsPct, fill, KpiMath.ratio(otifHits, otifTotal), deliveredInMonth.size(),
                co2 == null ? null : KpiMath.round1(co2 / 1000.0), km == null ? null : Math.round(km) * 1.0,
                gmv, active.size(), (int) facts.companiesRegistered(from, to));
    }

    private static Instant deliveredAt(OrderRow o) {
        return o.deliveredAt() != null ? o.deliveredAt() : o.completedAt();
    }

    // ------------------------------------------------------------------------------------------- series

    public List<Dto.GmvOutcomePoint> gmvOutcome() {
        List<Dto.GmvOutcomePoint> points = new ArrayList<>();
        for (YearMonth month : Months.last(6, clock)) {
            double delivered = 0;
            double inTransit = 0;
            double undelivered = 0;
            for (OrderRow o : facts.ordersSubmitted(Months.start(month, clock.getZone()), Months.end(month, clock.getZone()))) {
                double gmv = o.gmv().doubleValue();
                if (o.delivered()) {
                    delivered += gmv;
                } else if (o.cancelled()) {
                    undelivered += gmv;
                } else {
                    inTransit += gmv;
                }
            }
            points.add(new Dto.GmvOutcomePoint(month.toString(), round2(delivered), round2(inTransit), round2(undelivered)));
        }
        return points;
    }

    public Dto.CategoryShares categoryShares(String period) {
        YearMonth month = Months.parse(period, clock);
        List<OrderRow> orders = facts.ordersSubmitted(Months.start(month, clock.getZone()), Months.end(month, clock.getZone()))
                .stream().filter(o -> !o.cancelled()).toList();
        List<LineRow> lines = facts.lines(orders.stream().map(OrderRow::orderId).toList());
        Map<String, String> labels = new LinkedHashMap<>();
        Map<String, BigDecimal> revenue = new LinkedHashMap<>();
        BigDecimal total = BigDecimal.ZERO;
        for (LineRow l : lines) {
            String key = l.categoryKey() == null ? "other" : l.categoryKey();
            labels.putIfAbsent(key, l.categoryLabel() == null ? "Inne" : l.categoryLabel());
            revenue.merge(key, KpiMath.nz(l.lineNet()), BigDecimal::add);
            total = total.add(KpiMath.nz(l.lineNet()));
        }
        List<Map.Entry<String, BigDecimal>> sorted = revenue.entrySet().stream()
                .filter(e -> !"other".equals(e.getKey()))
                .sorted(Map.Entry.<String, BigDecimal>comparingByValue().reversed()).toList();
        List<Dto.CategoryShare> slices = new ArrayList<>();
        BigDecimal rest = revenue.getOrDefault("other", BigDecimal.ZERO);
        for (int i = 0; i < sorted.size(); i++) {
            if (i < TOP_CATEGORIES) {
                slices.add(new Dto.CategoryShare(sorted.get(i).getKey(), labels.get(sorted.get(i).getKey()),
                        share(sorted.get(i).getValue(), total)));
            } else {
                rest = rest.add(sorted.get(i).getValue());
            }
        }
        if (rest.signum() > 0) {
            slices.add(new Dto.CategoryShare("other", "Inne", share(rest, total)));
        }
        return new Dto.CategoryShares(lines.size(), slices);
    }

    public List<Dto.SellerScoreRow> sellerScores() {
        Instant now = clock.instant();
        Map<UUID, List<OrderRow>> bySeller = facts.ordersSubmitted(now.minus(Duration.ofDays(90)), now).stream()
                .filter(o -> o.sellerId() != null)
                .collect(Collectors.groupingBy(OrderRow::sellerId));
        Map<UUID, String> names = facts.companyNames();
        // sellers known to the platform with no orders in the window are listed as NEW
        for (FactsDao.Company c : facts.companies()) {
            if (c.has("SELL")) {
                bySeller.putIfAbsent(c.id(), List.of());
            }
        }
        return bySeller.entrySet().stream()
                .map(e -> {
                    SellerReliability r = SellerReliability.of(e.getValue());
                    boolean isNew = r.score() == null;
                    return new Dto.SellerScoreRow(e.getKey().toString(), BuyerAnalyticsService.sellerName(e.getKey(), names),
                            r.score(), isNew || r.otif() == null ? null : KpiMath.round3(r.otif()),
                            isNew ? null : KpiMath.round3(r.disputeRate()), r.orders());
                })
                .sorted(Comparator.comparing((Dto.SellerScoreRow r) -> r.score() == null ? -1 : r.score()).reversed()
                        .thenComparing(Dto.SellerScoreRow::name))
                .toList();
    }

    public List<Dto.GmvTrendPoint> gmvTrend() {
        List<Dto.GmvTrendPoint> points = new ArrayList<>();
        for (YearMonth month : Months.last(6, clock)) {
            points.add(new Dto.GmvTrendPoint(month.toString(), gmvOf(month), gmvOf(month.minusYears(1))));
        }
        return points;
    }

    public List<Dto.NewCompaniesPoint> newCompanies() {
        List<Dto.NewCompaniesPoint> points = new ArrayList<>();
        for (YearMonth month : Months.last(6, clock)) {
            points.add(new Dto.NewCompaniesPoint(month.toString(), (int) facts.companiesRegistered(
                    Months.start(month, clock.getZone()), Months.end(month, clock.getZone()))));
        }
        return points;
    }

    private double gmvOf(YearMonth month) {
        return round2(facts.ordersSubmitted(Months.start(month, clock.getZone()), Months.end(month, clock.getZone()))
                .stream().filter(o -> !o.cancelled()).map(OrderRow::gmv).reduce(BigDecimal.ZERO, BigDecimal::add)
                .doubleValue());
    }

    private static double share(BigDecimal part, BigDecimal total) {
        return total.signum() == 0 ? 0 : part.divide(total, 3, RoundingMode.HALF_UP).doubleValue();
    }

    private static double round2(double v) {
        return Math.round(v * 100) / 100.0;
    }
}
