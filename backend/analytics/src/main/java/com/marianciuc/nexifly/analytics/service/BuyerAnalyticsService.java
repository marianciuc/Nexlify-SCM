package com.marianciuc.nexifly.analytics.service;

import com.marianciuc.nexifly.analytics.kpi.KpiMath;
import com.marianciuc.nexifly.analytics.query.FactsDao;
import com.marianciuc.nexifly.analytics.query.OrderRow;
import com.marianciuc.nexifly.analytics.web.Dto;
import com.marianciuc.nexifly.commons.error.ValidationException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** SCR-101 buyer analytics (note 13 §4: PURCHASER sees OTIF, lead time and Σ(C_solo − P_delivery) of own orders). */
@Service
public class BuyerAnalyticsService {

    static final Set<String> PERIODS = Set.of("7", "30", "90");
    /** Sellers with fewer delivered orders get no lead time (shown as "no data"). */
    static final int MIN_DELIVERIES_FOR_LEAD_TIME = 3;

    private final FactsDao facts;
    private final Clock clock;

    public BuyerAnalyticsService(FactsDao facts, Clock clock) {
        this.facts = facts;
        this.clock = clock;
    }

    public Dto.BuyerDashboardAnalytics dashboard(UUID buyer, String period) {
        String p = period == null ? "30" : period.trim();
        if (!PERIODS.contains(p)) {
            throw new ValidationException("ANALYTICS_INVALID_PERIOD", "period must be one of 7, 30, 90");
        }
        int days = Integer.parseInt(p);
        Instant now = clock.instant();
        Instant from = now.minus(Duration.ofDays(days));
        Instant prevFrom = from.minus(Duration.ofDays(days));
        List<OrderRow> orders = facts.ordersByBuyer(buyer, from, now).stream().filter(o -> !o.cancelled()).toList();
        List<OrderRow> previous = facts.ordersByBuyer(buyer, prevFrom, from).stream().filter(o -> !o.cancelled()).toList();
        Map<UUID, String> names = facts.companyNames();

        List<Dto.SavingsByOrder> savingsByOrder = new ArrayList<>();
        for (OrderRow o : orders.stream().sorted(Comparator.comparing(OrderRow::submittedAt).reversed()).toList()) {
            BigDecimal saving = savings(o);
            if (saving != null) {
                savingsByOrder.add(new Dto.SavingsByOrder(o.orderId().toString(), numberOf(o),
                        sellerName(o.sellerId(), names), KpiMath.moneyText(saving)));
            }
        }
        BigDecimal total = sumSavings(orders);
        BigDecimal previousTotal = sumSavings(previous);

        int otifTotal = 0;
        int otifHits = 0;
        for (OrderRow o : orders) {
            if (o.otifKnown()) {
                otifTotal++;
                otifHits += o.otif() ? 1 : 0;
            }
        }
        Double otif = KpiMath.ratio(otifHits, otifTotal);

        List<Double> leadHours = orders.stream().map(OrderRow::leadHours).filter(h -> h != null && h >= 0).toList();
        Double leadTimeDays = leadHours.isEmpty() ? null
                : KpiMath.round1(leadHours.stream().mapToDouble(Double::doubleValue).average().orElse(0) / 24.0);

        Map<UUID, List<Double>> leadBySeller = new LinkedHashMap<>();
        for (OrderRow o : orders) {
            if (o.sellerId() == null) {
                continue;
            }
            leadBySeller.computeIfAbsent(o.sellerId(), k -> new ArrayList<>());
            Double h = o.leadHours();
            if (h != null && h >= 0 && o.delivered()) {
                leadBySeller.get(o.sellerId()).add(h);
            }
        }
        Dto.FastestSeller fastest = leadBySeller.entrySet().stream()
                .filter(e -> e.getValue().size() >= MIN_DELIVERIES_FOR_LEAD_TIME)
                .map(e -> new Dto.FastestSeller(sellerName(e.getKey(), names),
                        KpiMath.round1(e.getValue().stream().mapToDouble(Double::doubleValue).average().orElse(0) / 24.0)))
                .min(Comparator.comparingDouble(Dto.FastestSeller::days))
                .orElse(null);
        List<String> noDataSellers = leadBySeller.entrySet().stream()
                .filter(e -> e.getValue().size() < MIN_DELIVERIES_FOR_LEAD_TIME)
                .map(e -> sellerName(e.getKey(), names))
                .sorted()
                .collect(Collectors.toList());

        List<Dto.MonthValue> months = new ArrayList<>();
        for (YearMonth month : Months.last(6, clock)) {
            BigDecimal spend = facts.ordersByBuyer(buyer, Months.start(month, clock.getZone()), Months.end(month, clock.getZone()))
                    .stream().filter(o -> !o.cancelled()).map(o -> KpiMath.nz(o.goodsNet()))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            months.add(new Dto.MonthValue(month.toString(), KpiMath.money(spend).doubleValue()));
        }

        return new Dto.BuyerDashboardAnalytics(p, orders.isEmpty(),
                total == null ? null : KpiMath.moneyText(total),
                KpiMath.deltaPct(total, previousTotal),
                savingsByOrder,
                otif == null ? null : KpiMath.round1(otif * 100),
                otifHits, otifTotal, leadTimeDays, fastest, noDataSellers, months);
    }

    /** Client savings of a delivered order: max(0, C_solo − P_delivery); null when the solo cost is unknown. */
    static BigDecimal savings(OrderRow o) {
        if (!o.delivered() || o.soloCostNet() == null || o.deliveryPriceNet() == null) {
            return null;
        }
        return o.soloCostNet().subtract(o.deliveryPriceNet()).max(BigDecimal.ZERO);
    }

    private static BigDecimal sumSavings(List<OrderRow> orders) {
        BigDecimal sum = null;
        for (OrderRow o : orders) {
            BigDecimal s = savings(o);
            if (s != null) {
                sum = sum == null ? s : sum.add(s);
            }
        }
        return sum;
    }

    static String numberOf(OrderRow o) {
        return o.number() != null ? o.number() : o.orderId().toString();
    }

    static String sellerName(UUID id, Map<UUID, String> names) {
        if (id == null) {
            return "—";
        }
        return names.getOrDefault(id, id.toString());
    }
}
