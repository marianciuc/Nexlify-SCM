package com.marianciuc.nexifly.analytics.forecast.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.function.IntToDoubleFunction;

/** Demand over lead time, safety stock, reorder point, order-up-to level and status (spec §5.9, decision 6). */
public final class Replenishment {

    private static final double EPS = 1e-9;

    private Replenishment() {
    }

    public static ReplenishmentPlan compute(ReplenishmentInput in) {
        int position = in.available() + in.onOrder();
        if (in.excluded()) {
            return empty(ReplenishmentStatus.EXCLUDED);
        }
        if (ForecastOutcome.NO_HISTORY.equals(in.forecastState())) {
            return empty(ReplenishmentStatus.NO_HISTORY);
        }
        IntToDoubleFunction f = in.forecastOfWeek();
        double leadWeeks = in.lead().days() / 7.0;
        double sigmaLWeeks = in.lead().sdDays() / 7.0;
        double dlt = sumWeeks(f, leadWeeks);
        double d = leadWeeks > 0 ? dlt / leadWeeks : f.applyAsDouble(1);
        boolean backtest = in.sigmaE() != null;
        double sigmaE = backtest ? in.sigmaE() : in.salesSd();
        double z = in.level().z();
        double ss = z * Math.sqrt(leadWeeks * sigmaE * sigmaE + d * d * sigmaLWeeks * sigmaLWeeks);
        int rop = ceil(dlt + ss);
        double review = sumWeeks(f, leadWeeks + in.reviewWeeks()) - dlt;
        int orderUpTo = ceil(dlt + ss + review);
        int suggested = Math.max(0, orderUpTo - position);

        double overstockThreshold = sumWeeks(f, leadWeeks + in.reviewWeeks() + in.overstockWeeks());
        boolean noDemand = ForecastOutcome.NO_DEMAND.equals(in.forecastState());
        boolean dead = in.available() > 0 && (noDemand
                || (in.daysSinceLastSale() != null && in.daysSinceLastSale() >= in.deadStockDays()));

        ReplenishmentStatus status;
        if (dead) {
            status = ReplenishmentStatus.DEAD;
            suggested = 0;
        } else if (d <= 0) {
            status = ReplenishmentStatus.OK;
            suggested = 0;
        } else if (position <= rop) {
            status = ReplenishmentStatus.ORDER_NOW;
        } else if (position <= rop + f.applyAsDouble(1)) {
            status = ReplenishmentStatus.ORDER_SOON;
        } else if (in.available() > overstockThreshold) {
            status = ReplenishmentStatus.OVERSTOCK;
        } else {
            status = ReplenishmentStatus.OK;
        }

        Integer excessQty = null;
        BigDecimal excessValue = null;
        if (status == ReplenishmentStatus.OVERSTOCK) {
            excessQty = in.available() - ceil(overstockThreshold);
            if (in.avgUnitCost() != null) {
                excessValue = BigDecimal.valueOf(excessQty).multiply(in.avgUnitCost()).setScale(2,
                        RoundingMode.HALF_UP);
            }
        }
        Double cover = d > 0 ? Round.q2(in.available() / d) : null;
        return new ReplenishmentPlan(status, Round.r4(d), Round.r4(dlt), Round.r4(ss), rop, orderUpTo, position,
                suggested, cover, excessQty, excessValue, Round.r4(leadWeeks), Round.r4(sigmaLWeeks),
                Round.r4(sigmaE), backtest ? ReplenishmentPlan.BACKTEST : ReplenishmentPlan.SALES_SD, z);
    }

    /** Σ of the forecast over the first {@code weeks} weeks, the last one weighted by the fractional part. */
    static double sumWeeks(IntToDoubleFunction f, double weeks) {
        int whole = (int) Math.floor(weeks + EPS);
        double sum = 0;
        for (int h = 1; h <= whole; h++) {
            sum += f.applyAsDouble(h);
        }
        double fraction = weeks - whole;
        if (fraction > EPS) {
            sum += fraction * f.applyAsDouble(whole + 1);
        }
        return sum;
    }

    private static int ceil(double x) {
        return (int) Math.ceil(x - EPS);
    }

    private static ReplenishmentPlan empty(ReplenishmentStatus status) {
        return new ReplenishmentPlan(status, 0, 0, 0, 0, 0, 0, 0, null, null, null, 0, 0, 0, null, 0);
    }
}
