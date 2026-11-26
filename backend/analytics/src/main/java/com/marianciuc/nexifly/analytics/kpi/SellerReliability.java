package com.marianciuc.nexifly.analytics.kpi;

import com.marianciuc.nexifly.analytics.query.OrderRow;

import java.util.List;

/**
 * Seller reliability S_s over a window of the seller's orders (note 36 §3).
 *
 * @param orders     orders in the window (denominator of cancel and dispute rates)
 * @param otifHits   delivered on time and in full
 * @param otifTotal  delivered orders with known OTIF flags
 * @param cancels    seller-fault cancellations
 * @param disputes   disputed orders
 * @param accepted   disputes decided for the buyer (CREDIT/REFUND)
 * @param score      S_s, null for NEW sellers (fewer than 5 orders)
 */
public record SellerReliability(int orders, int otifHits, int otifTotal, int cancels, int disputes, int accepted,
                                Double otif, double cancelRate, double disputeRate, Double readyOnTime,
                                Double score) {

    public static SellerReliability of(List<OrderRow> window) {
        int n = window.size();
        int otifTotal = 0;
        int otifHits = 0;
        int cancels = 0;
        int disputes = 0;
        int accepted = 0;
        int pickups = 0;
        int pickupFailures = 0;
        for (OrderRow o : window) {
            if (o.otifKnown()) {
                otifTotal++;
                if (o.otif()) {
                    otifHits++;
                }
            }
            if (o.sellerFaultCancel()) {
                cancels++;
            }
            if (o.disputed()) {
                disputes++;
                if (Boolean.TRUE.equals(o.disputeUpheld())) {
                    accepted++;
                }
            }
            pickups += o.pickups();
            pickupFailures += Math.min(o.pickupFailures(), o.pickups());
        }
        Double otif = KpiMath.ratio(otifHits, otifTotal);
        double cancelRate = n == 0 ? 0 : (double) cancels / n;
        // note 36: disputes resolved CREDIT/REFUND count; when no resolution data is projected yet, all disputes count
        int disputeCount = accepted > 0 ? accepted : disputes;
        double disputeRate = n == 0 ? 0 : (double) disputeCount / n;
        Double ready = pickups == 0 ? null : 1.0 - (double) pickupFailures / pickups;
        Double score = n < KpiMath.MIN_ORDERS_FOR_SCORE ? null
                : KpiMath.sellerScore(otif, cancelRate, disputeRate, ready);
        return new SellerReliability(n, otifHits, otifTotal, cancels, disputes, accepted, otif, cancelRate,
                disputeRate, ready, score);
    }

    /** Value used in rankings: S_s, or the neutral 70 for NEW sellers. */
    public double rankingValue() {
        return score == null ? KpiMath.NEW_SELLER_NEUTRAL : score;
    }
}
