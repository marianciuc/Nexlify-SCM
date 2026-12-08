package com.marianciuc.nexifly.analytics.forecast.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.marianciuc.nexifly.analytics.forecast.domain.ForecastWeeks;
import com.marianciuc.nexifly.analytics.forecast.domain.Round;
import com.marianciuc.nexifly.analytics.forecast.domain.StockHealthRules;
import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.HistoryWeek;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSales;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;

/** Weekly sales of one product by channel with velocities and revenue (spec §7.3), on every plan. */
@Service
public class ProductSalesService {

    public static final int MIN_WEEKS = 4;
    public static final int MAX_WEEKS = 156;

    private static final int VELOCITY_WEEKS = 52;

    private final ForecastDao dao;
    private final Clock clock;

    public ProductSalesService(ForecastDao dao, Clock clock) {
        this.dao = dao;
        this.clock = clock;
    }

    /**
     * @param weeks 4…156 complete weeks, the latest last
     * @throws BadRequestException 400 {@code VALIDATION_FAILED} for {@code weeks} out of range
     * @throws NotFoundException   404 for a product the company has no trace of (also another company's product)
     */
    public ProductSales sales(UUID companyId, UUID productId, int weeks) {
        if (weeks < MIN_WEEKS || weeks > MAX_WEEKS) {
            throw new BadRequestException("weeks must be between " + MIN_WEEKS + " and " + MAX_WEEKS);
        }
        if (!dao.productKnown(companyId, productId)) {
            throw new NotFoundException("Product not found");
        }
        LocalDate asOf = ForecastWeeks.lastCompleteWeek(LocalDate.now(clock.withZone(NexlifyTime.ZONE)));
        LocalDate first = asOf.minusWeeks(Math.max(weeks, VELOCITY_WEEKS) - 1L);
        Map<LocalDate, double[]> demand = dao.weeklyDemand(companyId, Set.of(productId), first, asOf)
                .getOrDefault(productId, Map.of());

        List<HistoryWeek> history = new ArrayList<>();
        for (int i = weeks - 1; i >= 0; i--) {
            LocalDate week = asOf.minusWeeks(i);
            double[] v = demand.getOrDefault(week, new double[2]);
            history.add(new HistoryWeek(week.toString(), Round.q2(v[0]), Round.q2(v[1])));
        }
        double v4 = Velocity.raw(demand, asOf, 4);
        double v13 = Velocity.raw(demand, asOf, 13);
        double v52 = Velocity.raw(demand, asOf, VELOCITY_WEEKS);
        Instant windowStart = asOf.minusWeeks(weeks - 1L).atStartOfDay(NexlifyTime.ZONE).toInstant();
        Instant windowEnd = asOf.plusWeeks(1).atStartOfDay(NexlifyTime.ZONE).toInstant();
        return new ProductSales(productId.toString(), history, Round.q2(v4), Round.q2(v13), Round.q2(v52),
                StockHealthRules.trend(v4, v13),
                dao.lastSaleOf(companyId, productId).map(Instant::toString).orElse(null),
                Fmt.money(dao.revenueOf(companyId, productId, windowStart, windowEnd)));
    }
}
