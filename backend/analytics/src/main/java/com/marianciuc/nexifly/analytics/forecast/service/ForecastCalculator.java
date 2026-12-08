package com.marianciuc.nexifly.analytics.forecast.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntToDoubleFunction;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.marianciuc.nexifly.analytics.forecast.domain.BacktestPoint;
import com.marianciuc.nexifly.analytics.forecast.domain.BacktestResult;
import com.marianciuc.nexifly.analytics.forecast.domain.ForecastOutcome;
import com.marianciuc.nexifly.analytics.forecast.domain.ForecastPoint;
import com.marianciuc.nexifly.analytics.forecast.domain.ForecastWeeks;
import com.marianciuc.nexifly.analytics.forecast.domain.LeadTime;
import com.marianciuc.nexifly.analytics.forecast.domain.LeadTimeEstimator;
import com.marianciuc.nexifly.analytics.forecast.domain.ProductForecaster;
import com.marianciuc.nexifly.analytics.forecast.domain.PurchaseVerdict;
import com.marianciuc.nexifly.analytics.forecast.domain.PurchaseVerdicts;
import com.marianciuc.nexifly.analytics.forecast.domain.ReceiptLine;
import com.marianciuc.nexifly.analytics.forecast.domain.Replenishment;
import com.marianciuc.nexifly.analytics.forecast.domain.ReplenishmentInput;
import com.marianciuc.nexifly.analytics.forecast.domain.ReplenishmentPlan;
import com.marianciuc.nexifly.analytics.forecast.domain.ReplenishmentStatus;
import com.marianciuc.nexifly.analytics.forecast.domain.Round;
import com.marianciuc.nexifly.analytics.forecast.domain.Selection;
import com.marianciuc.nexifly.analytics.forecast.domain.WeeklySeries;
import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot;
import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot.ProductStock;
import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao;
import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao.ProductReceipt;
import com.marianciuc.nexifly.analytics.forecast.query.ResultRow;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSettingsView;
import com.marianciuc.nexifly.commons.time.NexlifyTime;

import tools.jackson.databind.json.JsonMapper;

/**
 * One result row per product of the snapshot (spec §5.3–§5.13): the demand series of both channels up to the last
 * complete week, the forecast, lead time, replenishment and the purchase verdict. Reads only analytics' own tables;
 * the snapshot was fetched before (no HTTP here). Products outside the snapshot never get a row.
 */
@Service
public class ForecastCalculator {

    /** Window of "purchased vs sold" and of days with nothing available (spec §5.13). */
    static final int VERDICT_WEEKS = 26;

    private final ForecastDao dao;
    private final JsonMapper json;

    public ForecastCalculator(ForecastDao dao, JsonMapper json) {
        this.dao = dao;
        this.json = json;
    }

    public List<ResultRow> compute(UUID companyId, InventorySnapshot snapshot, SettingsSnapshot settings,
                                   Map<UUID, ProductSettingsView> productSettings, LocalDate today,
                                   Set<UUID> onlyProducts) {
        List<ProductStock> products = snapshot.products().stream()
                .filter(p -> onlyProducts == null || onlyProducts.contains(p.productId()))
                .toList();
        if (products.isEmpty()) {
            return List.of();
        }
        LocalDate asOf = ForecastWeeks.lastCompleteWeek(today);
        Set<UUID> ids = products.stream().map(ProductStock::productId).collect(Collectors.toSet());
        Inputs in = new Inputs(asOf, today, settings, productSettings,
                dao.weeklyDemand(companyId, ids, asOf.minusWeeks(WeeklySeries.MAX_WEEKS - 1L), asOf),
                dao.lastSale(companyId),
                dao.purchasedAndSold26(companyId, asOf.minusWeeks(VERDICT_WEEKS - 1L), asOf),
                dao.productsWithZeroAvailableDay(companyId, today.minusWeeks(VERDICT_WEEKS)),
                dao.receipts(companyId, today.minusDays(LeadTimeEstimator.WINDOW_DAYS)));
        List<ResultRow> rows = new ArrayList<>(products.size());
        for (ProductStock p : products) {
            rows.add(row(companyId, p, in));
        }
        return rows;
    }

    private record Inputs(LocalDate asOf, LocalDate today, SettingsSnapshot settings,
                          Map<UUID, ProductSettingsView> productSettings,
                          Map<UUID, Map<LocalDate, double[]>> demand, Map<UUID, Instant> lastSale,
                          Map<UUID, int[]> purchasedSold, Set<UUID> zeroAvailable, List<ProductReceipt> receipts) {
    }

    private ResultRow row(UUID companyId, ProductStock p, Inputs in) {
        UUID id = p.productId();
        Map<LocalDate, double[]> weeks = in.demand().getOrDefault(id, Map.of());
        Map<LocalDate, Double> total = new HashMap<>();
        weeks.forEach((week, v) -> total.put(week, v[0] + v[1]));
        WeeklySeries series = WeeklySeries.build(total, in.asOf(), WeeklySeries.MAX_WEEKS);
        ForecastOutcome outcome = ProductForecaster.forecast(series, in.asOf());
        Selection selection = outcome.selection();

        ProductSettingsView ps = in.productSettings().get(id);
        LeadTime lead = leadTime(p, ps, in);
        IntToDoubleFunction forecastOfWeek = selection == null ? h -> 0
                : h -> selection.fitted().valueFor(in.asOf().plusWeeks(h));
        Instant lastSale = in.lastSale().get(id);
        Integer daysSinceLastSale = lastSale == null ? null
                : (int) ChronoUnit.DAYS.between(lastSale.atZone(NexlifyTime.ZONE).toLocalDate(), in.today());
        SettingsSnapshot s = in.settings();
        ReplenishmentPlan plan = Replenishment.compute(new ReplenishmentInput(outcome.state(), forecastOfWeek,
                selection == null ? null : selection.chosen().sigmaE(), salesSd(series.values()), lead, s.level(),
                s.reviewWeeks(), s.overstockWeeks(), s.deadStockDays(), p.available(), p.onOrder(),
                p.avgUnitCost(), daysSinceLastSale, ps != null && ps.excluded()));
        boolean noPlan = plan.status() == ReplenishmentStatus.NO_HISTORY
                || plan.status() == ReplenishmentStatus.EXCLUDED;

        int[] ps26 = in.purchasedSold().getOrDefault(id, new int[2]);
        String verdict = noPlan ? null : PurchaseVerdicts.of(ps26[0], ps26[1], plan.coverWeeks(),
                        plan.leadTimeWeeks() + s.reviewWeeks() + s.overstockWeeks(), plan.status(),
                        in.zeroAvailable().contains(id))
                .map(PurchaseVerdict::name).orElse(null);
        BacktestResult chosen = selection == null ? null : selection.chosen();

        return new ResultRow(companyId, id, plan.status().name(), demandClass(outcome),
                selection == null ? null : selection.method().name(), r2(selection == null ? null : selection.alpha()),
                series.length(), velocity(weeks, in.asOf(), 4), velocity(weeks, in.asOf(), 13),
                velocity(weeks, in.asOf(), 52), lastSale, noPlan ? null : Round.q2(plan.d()),
                outcome.path().isEmpty() ? null : forecastJson(outcome.path()),
                chosen == null ? null : backtestJson(chosen.points()),
                selection == null ? null : candidatesJson(selection.candidates()),
                outcome.seasonalIndices() == null ? null : indicesJson(outcome.seasonalIndices()),
                r4(chosen == null ? null : chosen.wape()), r4(chosen == null ? null : chosen.bias()),
                r4(chosen == null ? null : chosen.mase()), r4(selection == null ? null : selection.baselineWape()),
                r4(chosen == null ? null : chosen.sigmaE()), Round.q2(lead.days()), Round.q2(lead.sdDays()),
                lead.source().name(), lead.observations().size(), lead.supplierId(), lead.supplierName(),
                noPlan ? null : Round.q2(plan.dlt()), noPlan ? null : Round.q2(plan.safetyStock()),
                noPlan ? null : plan.reorderPoint(), noPlan ? null : plan.orderUpTo(), p.available(), p.onOrder(),
                plan.suggestedQty(), plan.coverWeeks(), plan.excessQty(), plan.excessValue(), currentRop(p),
                ps26[0], ps26[1], verdict, noPlan ? null : calcJson(plan, lead));
    }

    /**
     * Spec §5.8: the supplier of the product's last live PZ of a purchase order (else the snapshot's last supplier);
     * observations of that pair, then of that supplier over all products.
     */
    private static LeadTime leadTime(ProductStock p, ProductSettingsView ps, Inputs in) {
        ReceiptLine last = in.receipts().stream()
                .filter(r -> r.productId().equals(p.productId()) && !r.line().reversed() && r.line().postedAt() != null)
                .map(ProductReceipt::line)
                .max(Comparator.comparing(ReceiptLine::postedAt))
                .orElse(null);
        UUID supplierId = last != null ? last.supplierId() : p.lastSupplier() == null ? null : p.lastSupplier().id();
        String supplierName = last != null ? last.supplierName()
                : p.lastSupplier() == null ? null : p.lastSupplier().name();
        List<ReceiptLine> ofSupplier = supplierId == null ? List.of() : in.receipts().stream()
                .filter(r -> supplierId.equals(r.line().supplierId()))
                .map(ProductReceipt::line)
                .toList();
        List<ReceiptLine> pair = supplierId == null ? List.of() : in.receipts().stream()
                .filter(r -> supplierId.equals(r.line().supplierId()) && r.productId().equals(p.productId()))
                .map(ProductReceipt::line)
                .toList();
        return LeadTimeEstimator.estimate(ps == null ? null : ps.leadTimeDays(),
                        LeadTimeEstimator.observations(pair, in.today()),
                        LeadTimeEstimator.observations(ofSupplier, in.today()), in.settings().defaultLeadTimeDays())
                .withSupplier(supplierId, supplierName);
    }

    private static String demandClass(ForecastOutcome outcome) {
        if (outcome.classification() != null) {
            return outcome.classification().demandClass().name();
        }
        return ForecastOutcome.NO_DEMAND.equals(outcome.state()) ? ForecastOutcome.NO_DEMAND : null;
    }

    /** Mean weekly demand of the last {@code n} complete weeks (weeks before the first sale count as 0). */
    private static double velocity(Map<LocalDate, double[]> weeks, LocalDate asOf, int n) {
        LocalDate from = asOf.minusWeeks(n - 1L);
        double sum = 0;
        for (Map.Entry<LocalDate, double[]> e : weeks.entrySet()) {
            if (!e.getKey().isBefore(from) && !e.getKey().isAfter(asOf)) {
                sum += e.getValue()[0] + e.getValue()[1];
            }
        }
        return Round.q2(sum / n);
    }

    /** Sample standard deviation of the weekly series (σ_e when there is no backtest); 0 under 2 weeks. */
    static double salesSd(double[] y) {
        if (y.length < 2) {
            return 0;
        }
        double mean = 0;
        for (double v : y) {
            mean += v;
        }
        mean /= y.length;
        double ss = 0;
        for (double v : y) {
            ss += (v - mean) * (v - mean);
        }
        return Math.sqrt(ss / (y.length - 1));
    }

    /** Σ of the warehouses' reorder points; null when no warehouse has one. */
    private static Integer currentRop(ProductStock p) {
        if (p.levels() == null) {
            return null;
        }
        List<Integer> rops = p.levels().stream().map(InventorySnapshot.Level::reorderPoint).filter(Objects::nonNull)
                .toList();
        return rops.isEmpty() ? null : rops.stream().mapToInt(Integer::intValue).sum();
    }

    // ------------------------------------------------------------------------------------------------ JSON

    private String forecastJson(List<ForecastPoint> path) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ForecastPoint f : path) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("week", f.week().toString());
            m.put("value", Round.q2(f.value()));
            m.put("lo80", Round.q2(f.lo80()));
            m.put("hi80", Round.q2(f.hi80()));
            out.add(m);
        }
        return json.writeValueAsString(out);
    }

    private String backtestJson(List<BacktestPoint> points) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (BacktestPoint b : points) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("week", b.week().toString());
            m.put("actual", Round.q2(b.actual()));
            m.put("forecast", Round.q2(b.forecast()));
            out.add(m);
        }
        return json.writeValueAsString(out);
    }

    private String candidatesJson(List<BacktestResult> candidates) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (BacktestResult c : candidates) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("method", c.method().name());
            m.put("alpha", r2(c.alpha()));
            m.put("wape", r4(c.wape()));
            m.put("bias", r4(c.bias()));
            m.put("mase", r4(c.mase()));
            m.put("sigmaE", r4(c.sigmaE()));
            m.put("reason", c.reason());
            m.put("maseReason", c.maseReason());
            out.add(m);
        }
        return json.writeValueAsString(out);
    }

    /** The numbers behind the reorder point as the run used them (4 decimals), with the lead-time observations. */
    private String calcJson(ReplenishmentPlan plan, LeadTime lead) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("d", plan.d());
        m.put("dlt", plan.dlt());
        m.put("safetyStock", plan.safetyStock());
        m.put("leadTimeWeeks", plan.leadTimeWeeks());
        m.put("sigmaLWeeks", plan.sigmaLWeeks());
        m.put("sigmaE", plan.sigmaEUsed());
        m.put("sigmaESource", plan.sigmaESource());
        List<Map<String, Object>> obs = new ArrayList<>();
        for (LeadTime.Observation o : lead.observations()) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("purchaseOrderNumber", o.purchaseOrderNumber());
            x.put("supplierName", o.supplierName());
            x.put("sentOn", o.sentOn().toString());
            x.put("firstReceiptOn", o.firstReceiptOn().toString());
            x.put("documentNumber", o.documentNumber());
            x.put("days", o.days());
            obs.add(x);
        }
        m.put("observations", obs);
        return json.writeValueAsString(m);
    }

    private String indicesJson(double[] indices) {
        List<Double> out = new ArrayList<>(indices.length);
        for (double v : indices) {
            out.add(Round.r4(v));
        }
        return json.writeValueAsString(out);
    }

    private static Double r4(Double x) {
        return x == null ? null : Round.r4(x);
    }

    private static Double r2(Double x) {
        return x == null ? null : BigDecimal.valueOf(x).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }
}
