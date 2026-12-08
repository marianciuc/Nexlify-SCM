package com.marianciuc.nexifly.analytics.forecast.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.marianciuc.nexifly.analytics.forecast.domain.ForecastWeeks;
import com.marianciuc.nexifly.analytics.forecast.domain.Round;
import com.marianciuc.nexifly.analytics.forecast.domain.StockHealthRules;
import com.marianciuc.nexifly.analytics.forecast.domain.StockHealthStatus;
import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot;
import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot.AgeBucket;
import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot.ProductStock;
import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshotClient;
import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.AgeBucketView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.StockHealthItem;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.StockHealthTotals;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.StockHealthView;
import com.marianciuc.nexifly.analytics.plan.AnalyticsEntitlements;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.plan.PlanFeature;
import com.marianciuc.nexifly.commons.time.NexlifyTime;

/**
 * Dead stock and stock ageing (spec §5.14), on every plan: the live inventory snapshot plus the demand series, no
 * forecast. Not transactional: the snapshot is an HTTP call. The company always comes from the caller.
 */
@Service
public class StockHealthService {

    public static final int MIN_DEAD_DAYS = 30;
    public static final int MAX_DEAD_DAYS = 365;
    public static final int DEFAULT_DEAD_DAYS = 90;

    /** The five age buckets in the order of the API, with the least age (days) a batch of that bucket can have. */
    static final Map<String, Integer> BUCKETS = new LinkedHashMap<>();

    static {
        BUCKETS.put("D0_30", 0);
        BUCKETS.put("D31_90", 31);
        BUCKETS.put("D91_180", 91);
        BUCKETS.put("D181_365", 181);
        BUCKETS.put("D365_PLUS", 365);
    }

    private static final int VELOCITY_WEEKS = 52;

    private final ForecastDao dao;
    private final InventorySnapshotClient inventory;
    private final ForecastSettingsService settings;
    private final AnalyticsEntitlements entitlements;
    private final SnapshotStore store;
    private final Clock clock;

    public StockHealthService(ForecastDao dao, InventorySnapshotClient inventory, ForecastSettingsService settings,
                              AnalyticsEntitlements entitlements, SnapshotStore store, Clock clock) {
        this.store = store;
        this.dao = dao;
        this.inventory = inventory;
        this.settings = settings;
        this.entitlements = entitlements;
        this.clock = clock;
    }

    /**
     * @param deadDays 30…365 or null: then the company setting on Magazyn Pro, else 90
     * @throws BadRequestException 400 {@code VALIDATION_FAILED} for {@code deadDays} out of range
     */
    public StockHealthView view(UUID companyId, Integer deadDays) {
        if (deadDays != null && (deadDays < MIN_DEAD_DAYS || deadDays > MAX_DEAD_DAYS)) {
            throw new BadRequestException("deadDays must be between " + MIN_DEAD_DAYS + " and " + MAX_DEAD_DAYS);
        }
        int threshold = deadDays != null ? deadDays
                : entitlements.forCompany(companyId).has(PlanFeature.FORECAST)
                        ? settings.get(companyId).deadStockDays() : DEFAULT_DEAD_DAYS;
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        LocalDate asOf = ForecastWeeks.lastCompleteWeek(today);

        InventorySnapshot snapshot = inventory.snapshot(companyId);
        store.saveIdentities(companyId, snapshot);
        List<ProductStock> stocked = snapshot.products().stream().filter(p -> p.onHand() > 0).toList();
        Set<UUID> ids = stocked.stream().map(ProductStock::productId).collect(Collectors.toSet());
        Map<UUID, Map<LocalDate, double[]>> demand = dao.weeklyDemand(companyId, ids,
                asOf.minusWeeks(VELOCITY_WEEKS - 1L), asOf);
        Map<UUID, Instant> lastSale = dao.lastSale(companyId);
        Map<UUID, Instant> firstReceipt = dao.firstReceipts(companyId);

        List<StockHealthItem> items = new ArrayList<>();
        for (ProductStock p : stocked) {
            items.add(item(p, demand.getOrDefault(p.productId(), Map.of()), lastSale.get(p.productId()),
                    firstReceipt.get(p.productId()), asOf, today, threshold));
        }
        items.sort(Comparator.comparingInt((StockHealthItem i) -> StockHealthStatus.valueOf(i.status()).ordinal())
                .thenComparing((StockHealthItem i) -> new BigDecimal(i.valueNet()), Comparator.reverseOrder())
                .thenComparing(i -> i.name().toLowerCase(Locale.ROOT)).thenComparing(StockHealthItem::productId));
        return new StockHealthView(snapshot.asOf() != null ? snapshot.asOf().toString()
                : clock.instant().toString(), threshold, firmAgeing(items), totals(items), items);
    }

    private static StockHealthItem item(ProductStock p, Map<LocalDate, double[]> weeks, Instant lastSale,
                                        Instant firstReceipt, LocalDate asOf, LocalDate today, int threshold) {
        double v4 = Velocity.raw(weeks, asOf, 4);
        double v13 = Velocity.raw(weeks, asOf, 13);
        double v52 = Velocity.raw(weeks, asOf, VELOCITY_WEEKS);
        Integer daysWithoutSale = lastSale == null ? null : (int) days(lastSale, today);
        Double cover = v13 > 0 ? Round.q2(p.available() / v13) : null;
        Double coverRaw = v13 > 0 ? p.available() / v13 : null;
        StockHealthStatus status = StockHealthRules.status(p.available(), daysWithoutSale, threshold, coverRaw,
                stockAgeDays(p, firstReceipt, today));
        return new StockHealthItem(p.productId().toString(), p.sku(), p.name(), p.available(),
                Fmt.money(p.valueNet()), buckets(p.ageing()), Round.q2(v4), Round.q2(v13), Round.q2(v52),
                StockHealthRules.trend(v4, v13), lastSale == null ? null : lastSale.toString(), daysWithoutSale,
                cover, status.name());
    }

    /**
     * Days since the first receipt: the older of the first PZ known to analytics and the least age of the oldest batch
     * still in stock (stock that came before the events are not in the PZ lines); null when neither is known.
     */
    private static Integer stockAgeDays(ProductStock p, Instant firstReceipt, LocalDate today) {
        Integer fromPz = firstReceipt == null ? null : (int) days(firstReceipt, today);
        Integer fromBatches = null;
        if (p.ageing() != null) {
            for (AgeBucket b : p.ageing()) {
                Integer least = BUCKETS.get(b.bucket());
                if (b.qty() > 0 && least != null && (fromBatches == null || least > fromBatches)) {
                    fromBatches = least;
                }
            }
        }
        if (fromPz == null) {
            return fromBatches;
        }
        return fromBatches == null ? fromPz : Math.max(fromPz, fromBatches);
    }

    private static long days(Instant at, LocalDate today) {
        return ChronoUnit.DAYS.between(at.atZone(NexlifyTime.ZONE).toLocalDate(), today);
    }

    /** All five buckets in order, the missing ones as zero. */
    private static List<AgeBucketView> buckets(List<AgeBucket> ageing) {
        Map<String, AgeBucket> byName = new HashMap<>();
        if (ageing != null) {
            ageing.forEach(b -> byName.put(b.bucket(), b));
        }
        List<AgeBucketView> out = new ArrayList<>();
        for (String name : BUCKETS.keySet()) {
            AgeBucket b = byName.get(name);
            out.add(new AgeBucketView(name, b == null ? 0 : b.qty(), Fmt.money(b == null ? null : b.valueNet())));
        }
        return out;
    }

    private static List<AgeBucketView> firmAgeing(List<StockHealthItem> items) {
        List<AgeBucketView> out = new ArrayList<>();
        int i = 0;
        for (String name : BUCKETS.keySet()) {
            int idx = i++;
            int qty = items.stream().mapToInt(it -> it.ageing().get(idx).qty()).sum();
            BigDecimal value = items.stream().map(it -> new BigDecimal(it.ageing().get(idx).valueNet()))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            out.add(new AgeBucketView(name, qty, Fmt.money(value)));
        }
        return out;
    }

    private static StockHealthTotals totals(List<StockHealthItem> items) {
        BigDecimal value = BigDecimal.ZERO;
        BigDecimal dead = BigDecimal.ZERO;
        int deadCount = 0;
        for (StockHealthItem it : items) {
            value = value.add(new BigDecimal(it.valueNet()));
            if (StockHealthStatus.DEAD.name().equals(it.status())) {
                deadCount++;
                dead = dead.add(new BigDecimal(it.valueNet()));
            }
        }
        return new StockHealthTotals(items.stream().mapToInt(StockHealthItem::available).sum(), Fmt.money(value),
                deadCount, Fmt.money(dead));
    }
}
