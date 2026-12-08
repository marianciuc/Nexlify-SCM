package com.marianciuc.nexifly.analytics.forecast.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.marianciuc.nexifly.analytics.forecast.domain.ForecastMethod;
import com.marianciuc.nexifly.analytics.forecast.domain.LeadTime;
import com.marianciuc.nexifly.analytics.forecast.domain.LeadTimeEstimator;
import com.marianciuc.nexifly.analytics.forecast.domain.ReplenishmentStatus;
import com.marianciuc.nexifly.analytics.forecast.domain.Round;
import com.marianciuc.nexifly.analytics.forecast.domain.SeasonalIndices;
import com.marianciuc.nexifly.analytics.forecast.domain.ServiceLevel;
import com.marianciuc.nexifly.analytics.forecast.domain.WeeklySeries;
import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot;
import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot.ProductStock;
import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshotClient;
import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao;
import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao.LatestResult;
import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao.ProductDim;
import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao.ProductReceipt;
import com.marianciuc.nexifly.analytics.forecast.query.ResultRow;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.AuditView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.BacktestPointView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.CalculationView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.CandidateView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ForecastPointView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.HistoryWeek;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.LeadTimeObservationView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.LeadTimeView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.LevelView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ReplenishmentDetail;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ReplenishmentItem;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ReplenishmentList;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.RunHistoryRow;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.RunView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SeasonYear;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SeasonalityView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SettingsView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SupplierRef;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the replenishment screens read (spec §7.1): the latest stored result of every product of one company as items,
 * the product detail with everything behind its numbers, runs and audit. Reads only the company it is given; the only
 * outside call is the live stock-level read of the detail, made without any transaction (plan decision 8). Undefined
 * numbers stay null and carry their reason.
 */
@Service
public class ReplenishmentViews {

    /** Sort keys of the list; the first is the default. */
    static final List<String> SORTS = List.of("status", "name", "suggestedQty", "coverWeeks");
    static final int HISTORY_WEEKS = WeeklySeries.MAX_WEEKS;
    static final int RUNS_OF_PRODUCT = 20;
    static final int MAX_RUNS = 100;
    static final int MAX_AUDIT = 200;

    private static final String TOO_FEW_WEEKS = "TOO_FEW_WEEKS";
    private static final String NO_DEMAND = "NO_DEMAND";

    private final ForecastDao dao;
    private final ForecastSettingsService settings;
    private final InventorySnapshotClient inventory;
    private final JsonMapper json;
    private final Clock clock;

    public ReplenishmentViews(ForecastDao dao, ForecastSettingsService settings, InventorySnapshotClient inventory,
                              JsonMapper json, Clock clock) {
        this.dao = dao;
        this.settings = settings;
        this.inventory = inventory;
        this.json = json;
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------------ list

    /**
     * @param status one of the {@link ReplenishmentStatus} names, blank = all
     * @param sort   {@code status} (default, then name), {@code name}, {@code suggestedQty} (largest first) or
     *               {@code coverWeeks} (shortest first, undefined last)
     * @throws BadRequestException 400 {@code VALIDATION_FAILED} for an unknown status or sort
     */
    public ReplenishmentList list(UUID companyId, String status, String q, UUID supplierId, String sort) {
        ReplenishmentStatus wanted = status(status);
        String order = sort == null || sort.isBlank() ? SORTS.get(0) : sort;
        if (!SORTS.contains(order)) {
            throw new BadRequestException("sort must be one of " + SORTS);
        }
        SettingsView current = settings.get(companyId);
        Optional<RunView> run = dao.latestOkRun(companyId, staleBefore());
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (ReplenishmentStatus s : ReplenishmentStatus.values()) {
            counts.put(s.name(), 0);
        }
        if (run.isEmpty()) {
            return new ReplenishmentList(null, current, counts, List.of());
        }
        Map<UUID, ProductDim> dims = dao.productDims(companyId);
        Map<UUID, UUID> warehouses = dao.lastReceiptWarehouses(companyId);
        List<ReplenishmentItem> all = new ArrayList<>();
        for (LatestResult r : dao.latestResults(companyId)) {
            all.add(item(r.row(), dims.get(r.row().productId()), warehouses.get(r.row().productId())));
        }
        all.forEach(i -> counts.merge(i.status(), 1, Integer::sum));
        String needle = q == null ? "" : q.trim().toLowerCase();
        List<ReplenishmentItem> items = all.stream()
                .filter(i -> wanted == null || wanted.name().equals(i.status()))
                .filter(i -> needle.isEmpty() || i.sku().toLowerCase().contains(needle)
                        || i.name().toLowerCase().contains(needle))
                .filter(i -> supplierId == null || i.supplier() != null && supplierId.toString().equals(i.supplier().id()))
                .sorted(comparator(order))
                .toList();
        return new ReplenishmentList(run.get(), current, counts, items);
    }

    private static ReplenishmentStatus status(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return ReplenishmentStatus.valueOf(status);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("status must be one of " + List.of(ReplenishmentStatus.values()));
        }
    }

    private static Comparator<ReplenishmentItem> comparator(String sort) {
        Comparator<ReplenishmentItem> byName = Comparator.comparing((ReplenishmentItem i) -> i.name().toLowerCase())
                .thenComparing(ReplenishmentItem::sku).thenComparing(ReplenishmentItem::productId);
        return switch (sort) {
            case "name" -> byName;
            case "suggestedQty" -> Comparator.comparing(ReplenishmentItem::suggestedQty,
                    Comparator.nullsLast(Comparator.<Integer>reverseOrder())).thenComparing(byName);
            case "coverWeeks" -> Comparator.comparing(ReplenishmentItem::coverWeeks,
                    Comparator.nullsLast(Comparator.<Double>naturalOrder())).thenComparing(byName);
            default -> Comparator.comparing((ReplenishmentItem i) -> ReplenishmentStatus.valueOf(i.status()))
                    .thenComparing(byName);
        };
    }

    /** One product as the list shows it, null when it has no stored result (never in a snapshot). */
    public ReplenishmentItem item(UUID companyId, UUID productId) {
        return dao.latestResult(companyId, productId)
                .map(r -> item(r.row(), dao.productDims(companyId).get(productId),
                        dao.lastReceiptWarehouses(companyId).get(productId)))
                .orElse(null);
    }

    private ReplenishmentItem item(ResultRow r, ProductDim dim, UUID warehouse) {
        String id = r.productId().toString();
        return new ReplenishmentItem(id, dim == null ? id : dim.sku(), dim == null ? id : dim.name(),
                dim == null ? null : dim.unit(), r.status(), r.demandClass(), r.method(), r.velocity4w(),
                r.velocity13w(), r.forecastWeekly(), r.wape(), wapeReason(r), quality(r.wape()), r.leadTimeDays(),
                r.leadTimeSource(), r.safetyStock(), r.reorderPoint(), r.currentRopTotal(), r.available(),
                r.onOrder(), r.suggestedQty(), r.coverWeeks(), r.excessQty(),
                r.excessValue() == null ? null : r.excessValue().setScale(2, java.math.RoundingMode.HALF_UP)
                        .toPlainString(),
                r.purchaseVerdict(), r.purchased26w(), r.sold26w(),
                r.supplierId() == null ? null : new SupplierRef(r.supplierId().toString(), r.supplierName()),
                warehouse == null ? null : warehouse.toString());
    }

    /** GOOD at most 0.20, MODERATE at most 0.50, otherwise LOW; null without a WAPE. */
    static String quality(Double wape) {
        if (wape == null) {
            return null;
        }
        return wape <= 0.20 ? "GOOD" : wape <= 0.50 ? "MODERATE" : "LOW";
    }

    /** Why the WAPE is undefined: the chosen method's backtest reason, else the state of the product. */
    private String wapeReason(ResultRow r) {
        if (r.wape() != null) {
            return null;
        }
        if (r.method() != null && r.candidates() != null) {
            for (JsonNode c : json.readTree(r.candidates())) {
                if (r.method().equals(text(c, "method")) && text(c, "reason") != null) {
                    return text(c, "reason");
                }
            }
        }
        if (r.method() == null) {
            return NO_DEMAND.equals(r.demandClass()) ? NO_DEMAND : TOO_FEW_WEEKS;
        }
        return "NO_DEMAND_IN_BACKTEST";
    }

    // ------------------------------------------------------------------------------------------------ detail

    /**
     * Everything behind one product's numbers. The numbers come from its latest OK result; the stock levels are read
     * live from inventory (503 {@code DEPENDENCY_UNAVAILABLE} when it is down), after the 404 check and without a
     * transaction.
     *
     * @throws NotFoundException 404 {@code NOT_FOUND} when the company has no result for the product
     */
    public ReplenishmentDetail detail(UUID companyId, UUID productId) {
        LatestResult latest = dao.latestResult(companyId, productId)
                .orElseThrow(() -> new NotFoundException("Product " + productId + " not found"));
        ResultRow r = latest.row();
        ProductStock stock = stockOf(inventory.snapshot(companyId), productId);
        List<LevelView> levels = stock == null || stock.levels() == null ? List.of() : stock.levels().stream()
                .map(l -> new LevelView(l.warehouseId().toString(), l.code(), l.reorderPoint(), l.maxLevel(),
                        l.reorderQty()))
                .toList();
        UUID warehouse = dao.lastReceiptWarehouses(companyId).get(productId);
        if (warehouse == null && levels.size() == 1) {
            warehouse = UUID.fromString(levels.get(0).warehouseId());
        }
        ReplenishmentItem item = item(r, dao.productDims(companyId).get(productId), warehouse);

        RunView run = dao.run(companyId, latest.runId(), staleBefore()).orElseThrow();
        LocalDate asOf = LocalDate.parse(run.asOfWeek());
        Map<LocalDate, double[]> demand = dao.weeklyDemand(companyId, Set.of(productId),
                asOf.minusWeeks(HISTORY_WEEKS - 1L), asOf).getOrDefault(productId, Map.of());
        List<HistoryWeek> history = history(demand, asOf);
        JsonNode indices = r.seasonalIndices() == null ? null : json.readTree(r.seasonalIndices());
        List<Double> idx = numbers(indices);

        return new ReplenishmentDetail(item, latest.runId().toString(), history, forecast(r), backtest(r),
                candidates(r), r.baselineWape(), seasonality(r, idx, history), leadTime(companyId, r),
                calculation(companyId, latest, demand, asOf), levels, runsOf(companyId, productId),
                settings.getProduct(companyId, productId));
    }

    private static ProductStock stockOf(InventorySnapshot snapshot, UUID productId) {
        return snapshot.products().stream().filter(p -> productId.equals(p.productId())).findFirst().orElse(null);
    }

    private static List<HistoryWeek> history(Map<LocalDate, double[]> demand, LocalDate asOf) {
        List<HistoryWeek> out = new ArrayList<>(HISTORY_WEEKS);
        for (int i = HISTORY_WEEKS - 1; i >= 0; i--) {
            LocalDate week = asOf.minusWeeks(i);
            double[] v = demand.getOrDefault(week, new double[2]);
            out.add(new HistoryWeek(week.toString(), Round.q2(v[0]), Round.q2(v[1])));
        }
        return out;
    }

    private List<ForecastPointView> forecast(ResultRow r) {
        List<ForecastPointView> out = new ArrayList<>();
        if (r.forecast() != null) {
            for (JsonNode n : json.readTree(r.forecast())) {
                out.add(new ForecastPointView(text(n, "week"), n.path("value").asDouble(), n.path("lo80").asDouble(),
                        n.path("hi80").asDouble()));
            }
        }
        return out;
    }

    private List<BacktestPointView> backtest(ResultRow r) {
        List<BacktestPointView> out = new ArrayList<>();
        if (r.backtest() != null) {
            for (JsonNode n : json.readTree(r.backtest())) {
                out.add(new BacktestPointView(text(n, "week"), n.path("actual").asDouble(),
                        n.path("forecast").asDouble()));
            }
        }
        return out;
    }

    private List<CandidateView> candidates(ResultRow r) {
        List<CandidateView> out = new ArrayList<>();
        if (r.candidates() != null) {
            for (JsonNode n : json.readTree(r.candidates())) {
                out.add(new CandidateView(text(n, "method"), number(n, "alpha"), number(n, "wape"),
                        number(n, "bias"), number(n, "mase"), number(n, "sigmaE"), text(n, "reason")));
            }
        }
        return out;
    }

    /**
     * Indices as stored; the strength label of the chosen method; one row per calendar year of the history with the
     * mean weekly demand of each month (weeks counted from the first sale, a week's month is its Thursday's; a month
     * with no week in that year is null).
     */
    private SeasonalityView seasonality(ResultRow r, List<Double> indices, List<HistoryWeek> history) {
        String strength = "NONE";
        if (r.method() != null && !indices.isEmpty()) {
            strength = SeasonalIndices.label(ForecastMethod.valueOf(r.method()),
                    indices.stream().mapToDouble(Double::doubleValue).toArray());
        }
        String reason = r.historyWeeks() < SeasonalIndices.MIN_WEEKS ? "SHORT_HISTORY" : null;
        List<SeasonYear> years = new ArrayList<>();
        if (!indices.isEmpty()) {
            Map<Integer, double[][]> sums = new TreeMap<>();
            boolean started = false;
            for (HistoryWeek h : history) {
                double total = h.direct() + h.market();
                started |= total > 0;
                if (!started) {
                    continue;
                }
                LocalDate thursday = LocalDate.parse(h.week()).plusDays(3);
                double[][] year = sums.computeIfAbsent(thursday.getYear(), y -> new double[2][12]);
                year[0][thursday.getMonthValue() - 1] += total;
                year[1][thursday.getMonthValue() - 1] += 1;
            }
            sums.forEach((year, s) -> {
                List<Double> months = new ArrayList<>(12);
                for (int m = 0; m < 12; m++) {
                    months.add(s[1][m] == 0 ? null : Round.q2(s[0][m] / s[1][m]));
                }
                years.add(new SeasonYear(year, months));
            });
        }
        return new SeasonalityView(indices, strength, reason, years);
    }

    /**
     * The observations behind the lead time (the last ten of the pair or of the supplier, as the estimator used them);
     * none for an override or the default.
     */
    private LeadTimeView leadTime(UUID companyId, ResultRow r) {
        List<LeadTimeObservationView> observations = new ArrayList<>();
        String source = r.leadTimeSource();
        if (("OBSERVED_PRODUCT".equals(source) || "OBSERVED_SUPPLIER".equals(source)) && r.supplierId() != null) {
            LocalDate today = today();
            List<ProductReceipt> receipts = dao.receipts(companyId, today.minusDays(LeadTimeEstimator.WINDOW_DAYS))
                    .stream().filter(x -> r.supplierId().equals(x.line().supplierId())).toList();
            List<LeadTime.Observation> all = LeadTimeEstimator.observations(receipts.stream()
                    .filter(x -> "OBSERVED_SUPPLIER".equals(source) || x.productId().equals(r.productId()))
                    .map(ProductReceipt::line).toList(), today);
            all.subList(Math.max(0, all.size() - LeadTimeEstimator.LAST), all.size())
                    .forEach(o -> observations.add(new LeadTimeObservationView(o.purchaseOrderNumber(),
                            o.supplierName(), o.sentOn().toString(), o.firstReceiptOn().toString(),
                            o.documentNumber(), o.days())));
        }
        return new LeadTimeView(r.leadTimeDays(), r.leadTimeSdDays(), source, observations);
    }

    /** The reorder point formula with the numbers of the stored result; null when the product has no plan. */
    private CalculationView calculation(UUID companyId, LatestResult latest, Map<LocalDate, double[]> demand,
                                        LocalDate asOf) {
        ResultRow r = latest.row();
        if (r.reorderPoint() == null || r.dlt() == null || r.safetyStock() == null || r.orderUpTo() == null
                || r.forecastWeekly() == null || r.leadTimeDays() == null) {
            return null;
        }
        JsonNode run = json.readTree(dao.runSettings(companyId, latest.runId()).orElseThrow());
        String level = text(run, "serviceLevel");
        double z = ServiceLevel.of(new BigDecimal(level)).orElseThrow().z();
        boolean backtest = r.sigmaE() != null;
        Double sigmaE = r.sigmaE();
        if (!backtest) {
            Map<LocalDate, Double> total = new HashMap<>();
            demand.forEach((week, v) -> total.put(week, v[0] + v[1]));
            sigmaE = Round.r4(ForecastCalculator.salesSd(WeeklySeries.build(total, asOf, WeeklySeries.MAX_WEEKS)
                    .values()));
        }
        double sdDays = r.leadTimeSdDays() == null ? 0 : r.leadTimeSdDays();
        return new CalculationView(z, level, Round.r4(r.leadTimeDays() / 7.0), sigmaE,
                backtest ? "BACKTEST" : "SALES_SD", r.forecastWeekly(), Round.r4(sdDays / 7.0), r.dlt(),
                r.safetyStock(), r.reorderPoint(), run.path("reviewWeeks").asInt(), r.orderUpTo(),
                (r.available() == null ? 0 : r.available()) + (r.onOrder() == null ? 0 : r.onOrder()));
    }

    private List<RunHistoryRow> runsOf(UUID companyId, UUID productId) {
        return dao.resultsOfProduct(companyId, productId, RUNS_OF_PRODUCT).stream()
                .map(x -> new RunHistoryRow(x.runId().toString(), instant(x.finishedAt()), x.trigger(),
                        x.requestedByEmail(), x.method(), x.forecastWeekly(), x.reorderPoint(), x.wape()))
                .toList();
    }

    // ------------------------------------------------------------------------------------------------ runs, audit

    /** Latest runs first; {@code limit} is clamped to 1…100. */
    public List<RunView> runs(UUID companyId, int limit) {
        return dao.runs(companyId, Math.max(1, Math.min(MAX_RUNS, limit)), staleBefore());
    }

    /** Settings and run journal, newest first; {@code limit} is clamped to 1…200; {@code productId} null = all. */
    public List<AuditView> audit(UUID companyId, UUID productId, int limit) {
        return dao.audit(companyId, productId, Math.max(1, Math.min(MAX_AUDIT, limit))).stream()
                .map(a -> new AuditView(Long.toString(a.id()), a.at().toString(), a.actorEmail(), a.action(),
                        a.productId() == null ? null : a.productId().toString(), details(a.details())))
                .toList();
    }

    private Map<String, Object> details(String detailsJson) {
        Map<String, Object> out = new LinkedHashMap<>();
        json.readTree(detailsJson).properties().forEach(e -> out.put(e.getKey(), plain(e.getValue())));
        return out;
    }

    private Object plain(JsonNode n) {
        if (n.isNull() || n.isMissingNode()) {
            return null;
        }
        if (n.isObject()) {
            Map<String, Object> m = new LinkedHashMap<>();
            n.properties().forEach(e -> m.put(e.getKey(), plain(e.getValue())));
            return m;
        }
        if (n.isArray()) {
            List<Object> l = new ArrayList<>();
            n.forEach(x -> l.add(plain(x)));
            return l;
        }
        if (n.isBoolean()) {
            return n.asBoolean();
        }
        if (n.isIntegralNumber()) {
            return n.asLong();
        }
        if (n.isNumber()) {
            return n.asDouble();
        }
        return n.asString();
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private Instant staleBefore() {
        return clock.instant().minus(ForecastRunService.STALE_AFTER);
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(NexlifyTime.ZONE));
    }

    private static String instant(Instant at) {
        return at == null ? null : at.toString();
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.path(field);
        return v.isNull() || v.isMissingNode() ? null : v.asString();
    }

    private static Double number(JsonNode n, String field) {
        JsonNode v = n.path(field);
        return v.isNull() || v.isMissingNode() ? null : v.asDouble();
    }

    private static List<Double> numbers(JsonNode array) {
        List<Double> out = new ArrayList<>();
        if (array != null && array.isArray()) {
            array.forEach(x -> out.add(x.asDouble()));
        }
        return out;
    }
}
