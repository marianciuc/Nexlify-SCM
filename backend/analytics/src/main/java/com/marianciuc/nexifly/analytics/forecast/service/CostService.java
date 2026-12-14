package com.marianciuc.nexifly.analytics.forecast.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao;
import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao.CostAgg;
import com.marianciuc.nexifly.analytics.forecast.service.ProductNames.Name;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.CostRow;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.CostsView;
import com.marianciuc.nexifly.commons.time.NexlifyTime;

/**
 * Revenue, cost and margin per product (spec §5.15), on every plan: direct sales from live WZ lines, the marketplace
 * from the lines of this seller's live orders, and their sum. Lines without a cost are counted and left out of cost
 * and margin; the margin percentage is the margin over the revenue of the lines that have a cost, null when that is 0.
 */
@Service
public class CostService {

    static final String DIRECT = "DIRECT";
    static final String MARKET = "MARKET";
    static final String ALL = "ALL";

    private static final List<String> CHANNELS = List.of(DIRECT, MARKET, ALL);

    private final ForecastDao dao;
    private final ProductNames names;
    private final Clock clock;

    public CostService(ForecastDao dao, ProductNames names, Clock clock) {
        this.dao = dao;
        this.names = names;
        this.clock = clock;
    }

    public CostsView costs(UUID companyId, LocalDate from, LocalDate to) {
        AnalysisRange range = AnalysisRange.resolve(from, to, LocalDate.now(clock.withZone(NexlifyTime.ZONE)));
        Map<UUID, CostAgg> direct = index(dao.directCosts(companyId, range.start(), range.endExclusive()));
        Map<UUID, CostAgg> market = index(dao.marketCosts(companyId, range.start(), range.endExclusive()));
        Map<UUID, Boolean> products = new HashMap<>();
        direct.keySet().forEach(p -> products.put(p, true));
        market.keySet().forEach(p -> products.put(p, true));
        Map<UUID, Name> productNames = names.of(companyId, products.keySet());

        List<CostRow> rows = new ArrayList<>();
        for (UUID product : products.keySet()) {
            Name name = productNames.get(product);
            CostAgg d = direct.get(product);
            CostAgg m = market.get(product);
            if (d != null) {
                rows.add(row(product, name, DIRECT, d));
            }
            if (m != null) {
                rows.add(row(product, name, MARKET, m));
            }
            rows.add(row(product, name, ALL, sum(product, d, m)));
        }
        rows.sort(Comparator.comparing((CostRow r) -> r.name().toLowerCase(Locale.ROOT)).thenComparing(CostRow::sku)
                .thenComparing(CostRow::productId).thenComparingInt(r -> CHANNELS.indexOf(r.channel())));
        return new CostsView(range.from().toString(), range.to().toString(), rows);
    }

    private static Map<UUID, CostAgg> index(List<CostAgg> aggs) {
        Map<UUID, CostAgg> out = new HashMap<>();
        aggs.stream().filter(a -> a.productId() != null).forEach(a -> out.put(a.productId(), a));
        return out;
    }

    private static CostAgg sum(UUID product, CostAgg a, CostAgg b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return new CostAgg(product, a.qty() + b.qty(), a.revenue().add(b.revenue()),
                a.costedRevenue().add(b.costedRevenue()), a.cost().add(b.cost()), a.withoutCost() + b.withoutCost());
    }

    private static CostRow row(UUID product, Name name, String channel, CostAgg a) {
        BigDecimal margin = a.costedRevenue().subtract(a.cost());
        Double pct = a.costedRevenue().signum() == 0 ? null
                : margin.divide(a.costedRevenue(), 4, RoundingMode.HALF_UP).doubleValue();
        return new CostRow(product.toString(), name.sku(), name.name(), channel, (int) Math.round(a.qty()),
                Fmt.money(a.revenue()), Fmt.money(a.costedRevenue()), Fmt.money(a.cost()), Fmt.money(margin), pct, a.withoutCost());
    }
}
