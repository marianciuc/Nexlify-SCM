package com.marianciuc.nexifly.analytics.forecast.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.marianciuc.nexifly.analytics.forecast.domain.PriceStats;
import com.marianciuc.nexifly.analytics.forecast.domain.Round;
import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao;
import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao.OrderStart;
import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao.PriceLine;
import com.marianciuc.nexifly.analytics.forecast.service.ProductNames.Name;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.PriceRow;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductPrices;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.PurchasePriceList;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ReceiptRow;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SpendRow;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SupplierPriceRow;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SupplierRef;
import com.marianciuc.nexifly.commons.time.NexlifyTime;

/**
 * Purchase prices from the live PZ lines of purchase orders (spec §5.15), on every plan. A price is the net amount of
 * a line over its quantity, without extra costs. "Change" compares the last receipt with the previous one of the
 * period; the average of the preceding period of equal length is shown separately. Not transactional (names may call
 * inventory); the company always comes from the caller.
 */
@Service
public class PurchasePriceService {

    static final int TOP_INCREASES = 10;
    static final int MAX_RECEIPTS = 200;
    static final int HISTORY_YEARS = 3;
    static final int CHEAPEST_DAYS = 365;
    static final int CHEAPEST_MIN_RECEIPTS = 2;

    private final ForecastDao dao;
    private final ProductNames names;
    private final Clock clock;

    public PurchasePriceService(ForecastDao dao, ProductNames names, Clock clock) {
        this.dao = dao;
        this.names = names;
        this.clock = clock;
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(NexlifyTime.ZONE));
    }

    /** Prices over {@code from…to} (default the last 90 days) of one supplier or all. */
    public PurchasePriceList list(UUID companyId, LocalDate from, LocalDate to, UUID supplierId) {
        AnalysisRange range = AnalysisRange.resolve(from, to, today());
        List<PriceLine> lines = dao.priceLines(companyId, range.start(), range.endExclusive(), supplierId, null);
        AnalysisRange before = range.previous();
        List<PriceLine> previous = dao.priceLines(companyId, before.start(), before.endExclusive(), supplierId, null);

        Map<UUID, List<PriceLine>> byProduct = group(lines);
        Map<UUID, List<PriceLine>> previousByProduct = group(previous);
        Map<UUID, Name> productNames = names.of(companyId, byProduct.keySet());
        List<PriceRow> items = new ArrayList<>();
        byProduct.forEach((product, own) -> items.add(row(product, productNames.get(product), own,
                previousByProduct.getOrDefault(product, List.of()))));
        items.sort(Comparator.comparing((PriceRow r) -> r.name().toLowerCase(Locale.ROOT)).thenComparing(PriceRow::sku)
                .thenComparing(PriceRow::productId));
        List<PriceRow> top = items.stream().filter(r -> r.changePct() != null && r.changePct() > 0)
                .sorted(Comparator.comparing(PriceRow::changePct, Comparator.reverseOrder())
                        .thenComparing(r -> r.name().toLowerCase(Locale.ROOT)).thenComparing(PriceRow::productId))
                .limit(TOP_INCREASES).toList();
        return new PurchasePriceList(range.from().toString(), range.to().toString(), items, spend(lines), top);
    }

    private static Map<UUID, List<PriceLine>> group(List<PriceLine> lines) {
        Map<UUID, List<PriceLine>> out = new LinkedHashMap<>();
        lines.forEach(l -> out.computeIfAbsent(l.productId(), k -> new ArrayList<>()).add(l));
        return out;
    }

    private static PriceRow row(UUID product, Name name, List<PriceLine> own, List<PriceLine> previous) {
        PriceLine last = own.get(own.size() - 1);
        BigDecimal lastPrice = PriceStats.unitPrice(last.amountNet(), last.quantity());
        BigDecimal beforeLast = own.size() > 1
                ? PriceStats.unitPrice(own.get(own.size() - 2).amountNet(), own.get(own.size() - 2).quantity()) : null;
        List<BigDecimal> unit = own.stream().map(l -> PriceStats.unitPrice(l.amountNet(), l.quantity())).toList();
        SupplierRef supplier = last.supplierId() == null && last.supplierName() == null ? null
                : new SupplierRef(last.supplierId() == null ? null : last.supplierId().toString(),
                        last.supplierName());
        return new PriceRow(product.toString(), name.sku(), name.name(), Fmt.price(lastPrice), supplier,
                Fmt.price(average(own)), Fmt.price(average(previous)), PriceStats.changePct(lastPrice, beforeLast),
                Fmt.price(unit.stream().min(Comparator.naturalOrder()).orElse(null)),
                Fmt.price(unit.stream().max(Comparator.naturalOrder()).orElse(null)), own.size());
    }

    private static BigDecimal average(List<PriceLine> lines) {
        return PriceStats.weightedAverage(lines.stream().map(PriceLine::amountNet).toList(),
                lines.stream().map(PriceLine::quantity).toList());
    }

    private record SpendKey(String month, UUID supplierId) {
    }

    /** Purchase spend per Warsaw month of the PZ and supplier; the biggest supplier first within a month. */
    private static List<SpendRow> spend(List<PriceLine> lines) {
        Map<SpendKey, BigDecimal> sums = new HashMap<>();
        Map<SpendKey, String> supplierNames = new HashMap<>();
        for (PriceLine l : lines) {
            SpendKey key = new SpendKey(YearMonth.from(l.postedAt().atZone(NexlifyTime.ZONE)).toString(),
                    l.supplierId());
            sums.merge(key, l.amountNet(), BigDecimal::add);
            if (l.supplierName() != null) {
                supplierNames.put(key, l.supplierName());
            }
        }
        return sums.entrySet().stream()
                .sorted(Comparator.comparing((Map.Entry<SpendKey, BigDecimal> e) -> e.getKey().month())
                        .thenComparing(Map.Entry::getValue, Comparator.reverseOrder())
                        .thenComparing(e -> Objects.toString(e.getKey().supplierId(), "")))
                .map(e -> new SpendRow(e.getKey().month(),
                        e.getKey().supplierId() == null ? null : e.getKey().supplierId().toString(),
                        supplierNames.get(e.getKey()), Fmt.money(e.getValue())))
                .toList();
    }

    /**
     * Receipts of one product (newest first, at most 200 of the last 3 years), the prices per supplier and the cheapest
     * supplier: the lowest weighted average over 365 days among suppliers with at least 2 receipts. A product of
     * another company has no lines, so the answer is empty.
     */
    public ProductPrices product(UUID companyId, UUID productId) {
        LocalDate today = today();
        List<PriceLine> lines = dao.priceLines(companyId, AnalysisRange.startOf(today.minusYears(HISTORY_YEARS)),
                AnalysisRange.startOf(today.plusDays(1)), null, productId);
        Set<UUID> orders = new LinkedHashSet<>();
        lines.forEach(l -> orders.add(l.purchaseOrderId()));
        Map<UUID, Integer> leadDays = new HashMap<>();
        dao.orderStarts(companyId, orders).forEach((order, start) -> {
            Integer days = leadDays(start);
            if (days != null) {
                leadDays.put(order, days);
            }
        });

        List<ReceiptRow> receipts = new ArrayList<>();
        for (int i = lines.size() - 1; i >= 0 && receipts.size() < MAX_RECEIPTS; i--) {
            PriceLine l = lines.get(i);
            receipts.add(new ReceiptRow(l.postedAt().toString(), l.documentNumber(), l.purchaseOrderNumber(),
                    l.supplierName(), l.quantity(), Fmt.price(PriceStats.unitPrice(l.amountNet(), l.quantity())),
                    Fmt.money(l.amountNet()), leadDays.get(l.purchaseOrderId())));
        }

        Map<UUID, List<PriceLine>> bySupplier = new LinkedHashMap<>();
        lines.stream().filter(l -> l.supplierId() != null)
                .forEach(l -> bySupplier.computeIfAbsent(l.supplierId(), k -> new ArrayList<>()).add(l));
        List<SupplierPriceRow> suppliers = new ArrayList<>();
        bySupplier.forEach((supplier, own) -> suppliers.add(supplierRow(supplier, own, leadDays)));
        suppliers.sort(Comparator.comparing((SupplierPriceRow s) -> String.valueOf(s.name()).toLowerCase(Locale.ROOT))
                .thenComparing(SupplierPriceRow::supplierId));
        return new ProductPrices(receipts, suppliers, cheapest(bySupplier, today));
    }

    private static SupplierPriceRow supplierRow(UUID supplier, List<PriceLine> own, Map<UUID, Integer> leadDays) {
        PriceLine last = own.get(own.size() - 1);
        Map<UUID, Integer> perOrder = new LinkedHashMap<>();
        own.forEach(l -> {
            if (leadDays.containsKey(l.purchaseOrderId())) {
                perOrder.put(l.purchaseOrderId(), leadDays.get(l.purchaseOrderId()));
            }
        });
        Double avgLead = perOrder.isEmpty() ? null
                : Round.q2(perOrder.values().stream().mapToInt(Integer::intValue).average().orElse(0));
        return new SupplierPriceRow(supplier.toString(), last.supplierName(), Fmt.price(average(own)),
                Fmt.price(PriceStats.unitPrice(last.amountNet(), last.quantity())), own.size(), avgLead);
    }

    private static String cheapest(Map<UUID, List<PriceLine>> bySupplier, LocalDate today) {
        Instant from = AnalysisRange.startOf(today.minusDays(CHEAPEST_DAYS));
        UUID best = null;
        BigDecimal bestAvg = null;
        for (Map.Entry<UUID, List<PriceLine>> e : bySupplier.entrySet()) {
            List<PriceLine> recent = e.getValue().stream().filter(l -> !l.postedAt().isBefore(from)).toList();
            BigDecimal avg = recent.size() >= CHEAPEST_MIN_RECEIPTS ? average(recent) : null;
            if (avg != null && (bestAvg == null || avg.compareTo(bestAvg) < 0
                    || avg.compareTo(bestAvg) == 0 && e.getKey().compareTo(best) < 0)) {
                best = e.getKey();
                bestAvg = avg;
            }
        }
        return best == null ? null : best.toString();
    }

    /** Days from the date the order was sent (else its date) to the first live PZ; null when unknown or negative. */
    private static Integer leadDays(OrderStart start) {
        if (start.firstPostedAt() == null) {
            return null;
        }
        LocalDate sent = start.sentAt() != null ? start.sentAt().atZone(NexlifyTime.ZONE).toLocalDate()
                : start.orderDate();
        if (sent == null) {
            return null;
        }
        long days = ChronoUnit.DAYS.between(sent, start.firstPostedAt().atZone(NexlifyTime.ZONE).toLocalDate());
        return days < 0 ? null : (int) days;
    }
}
