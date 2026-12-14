package com.marianciuc.nexifly.analytics.forecast.web;

import java.util.List;

import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.AgeBucketView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSettingsSaved;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ReplenishmentDetail;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ReplenishmentItem;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ReplenishmentList;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.StockHealthItem;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.StockHealthTotals;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.StockHealthView;

/** Nulls the monetary stock values for a caller without cost visibility (a purchaser), leaving quantities intact. */
public final class CostMask {

    private CostMask() {
    }

    public static ReplenishmentList of(ReplenishmentList list) {
        if (ForecastRoles.canSeeCost()) {
            return list;
        }
        return new ReplenishmentList(list.run(), list.settings(), list.counts(),
                list.items().stream().map(CostMask::item).toList());
    }

    public static ReplenishmentDetail of(ReplenishmentDetail d) {
        if (ForecastRoles.canSeeCost()) {
            return d;
        }
        return new ReplenishmentDetail(item(d.item()), d.runId(), d.history(), d.forecast(), d.backtest(),
                d.candidates(), d.baselineWape(), d.seasonality(), d.leadTime(), d.calculation(), d.levels(),
                d.runs(), d.productSettings());
    }

    public static ProductSettingsSaved of(ProductSettingsSaved s) {
        return ForecastRoles.canSeeCost() || s.item() == null ? s
                : new ProductSettingsSaved(s.settings(), item(s.item()));
    }

    public static StockHealthView of(StockHealthView v) {
        if (ForecastRoles.canSeeCost()) {
            return v;
        }
        StockHealthTotals t = v.totals();
        return new StockHealthView(v.asOf(), v.deadStockDays(), buckets(v.ageing()),
                new StockHealthTotals(t.available(), null, t.deadCount(), null),
                v.items().stream().map(CostMask::item).toList());
    }

    private static ReplenishmentItem item(ReplenishmentItem i) {
        return new ReplenishmentItem(i.productId(), i.sku(), i.name(), i.unit(), i.status(), i.demandClass(),
                i.method(), i.velocity4w(), i.velocity13w(), i.forecastWeekly(), i.wape(), i.wapeReason(),
                i.wapeQuality(), i.leadTimeDays(), i.leadTimeSource(), i.safetyStock(), i.reorderPoint(),
                i.currentRopTotal(), i.available(), i.onOrder(), i.suggestedQty(), i.coverWeeks(), i.excessQty(),
                null, i.purchaseVerdict(), i.purchased26w(), i.sold26w(), i.supplier(), i.warehouseId());
    }

    private static StockHealthItem item(StockHealthItem i) {
        return new StockHealthItem(i.productId(), i.sku(), i.name(), i.available(), null, buckets(i.ageing()),
                i.velocity4w(), i.velocity13w(), i.velocity52w(), i.trend(), i.lastSaleAt(), i.daysWithoutSale(),
                i.coverWeeks(), i.status());
    }

    private static List<AgeBucketView> buckets(List<AgeBucketView> in) {
        return in.stream().map(b -> new AgeBucketView(b.bucket(), b.qty(), null)).toList();
    }
}
