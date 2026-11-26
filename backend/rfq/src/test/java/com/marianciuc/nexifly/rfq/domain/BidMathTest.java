package com.marianciuc.nexifly.rfq.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Bid comparison (note 23 §4, flow 43 §2): landed cost, deviation, scores, whole vs split, plan orders. */
class BidMathTest {

    static BidMath.LineRef line(String id, int qty, String target) {
        return new BidMath.LineRef(id, BigDecimal.valueOf(qty), target);
    }

    static BidMath.QuoteLine ql(String id, String price, int qty) {
        return new BidMath.QuoteLine(id, Cents.of(price), BigDecimal.valueOf(qty), false);
    }

    static BidMath.Quote quote(String seller, long delivery, double reliability, int lead, BidMath.QuoteLine... lines) {
        return new BidMath.Quote(seller, seller, List.of(lines), delivery, null, null, reliability, lead, true);
    }

    // flow 43: A quotes L1..L3 with 420,00 delivery, B only L1 (cheaper goods, 780,00 delivery), C L1 partial + L2
    final List<BidMath.LineRef> lines = List.of(line("L1", 400, "17.50"), line("L2", 100, "12.00"), line("L3", 30, "150.00"));
    final BidMath.Quote a = quote("A", 42000, 94.5, 2, ql("L1", "17.20", 400), ql("L2", "12.50", 100), ql("L3", "149.00", 30));
    final BidMath.Quote b = quote("B", 78000, 88, 4, ql("L1", "16.60", 400));
    final BidMath.Quote c = quote("C", 38000, 70, 3, ql("L1", "16.90", 250), ql("L2", "11.40", 100));

    @Test
    void landedUnitPriceIncludesTheDeliveryShare() {
        // A: 6 880 + 1 250 + 4 470 = 12 600 goods, 420 delivery → factor 1,0333 → L1 17,20 → 17,77
        assertThat(BidMath.goods(a, null)).isEqualTo(1_260_000);
        assertThat(BidMath.landedUnit(a, a.line("L1"))).isEqualTo(1777);
        // B is cheaper on goods but dearer landed (18,55 vs 17,77): the point of the matrix
        assertThat(BidMath.landedUnit(b, b.line("L1"))).isEqualTo(1855);
        assertThat(BidMath.landedTotal(a)).isEqualTo(1_302_000);
    }

    @Test
    void deviationFromTargetInPercentPoints() {
        assertThat(BidMath.deviationPct(1720, "17.50")).isEqualTo(-1.7);
        assertThat(BidMath.deviationPct(1250, "12.00")).isEqualTo(4.2);
        assertThat(BidMath.deviationPct(1250, null)).isZero();
    }

    @Test
    void bestWholeOnlyAmongFullBids() {
        BidMath.WholeOption whole = BidMath.bestWhole(lines, List.of(a, b, c));
        assertThat(whole.sellerId()).isEqualTo("A");
        assertThat(whole.total()).isEqualTo(1_302_000);
        assertThat(BidMath.bestWhole(lines, List.of(b, c))).isNull();
    }

    @Test
    void scoresRewardLandedPriceLeadTimeCompletenessAndReliability() {
        Map<String, Integer> scores = BidMath.scores(lines, List.of(a, b, c), Rfq.Weights.defaults());
        assertThat(scores.get("A")).isGreaterThan(scores.get("C")).isGreaterThan(scores.get("B"));
        assertThat(scores.get("A")).isBetween(90, 100);
    }

    @Test
    void substituteScoresLower() {
        BidMath.Quote sub = new BidMath.Quote("S", "S", List.of(new BidMath.QuoteLine("L1", 1720, BigDecimal.valueOf(400), true),
                ql("L2", "12.50", 100), ql("L3", "149.00", 30)), 42000, null, null, 94.5, 2, true);
        Map<String, Integer> scores = BidMath.scores(lines, List.of(a, sub), Rfq.Weights.defaults());
        assertThat(scores.get("S")).isLessThan(scores.get("A"));
    }

    @Test
    void splitReQuotesDeliveryPerSellerSoOneDeliveryCanWin() {
        // C is cheaper on L2 (11,40 vs 12,50) but a separate delivery makes the split dearer than "all to A"
        BidMath.Split split = BidMath.bestSplit(lines, List.of(a, c));
        assertThat(split.assignment()).containsEntry("L3", "A");
        // exhaustive: the chosen split is the minimum over every assignment of L1/L2 to A or C
        long min = Long.MAX_VALUE;
        for (String l1 : List.of("A", "C")) {
            for (String l2 : List.of("A", "C")) {
                min = Math.min(min, BidMath.assignmentTotal(lines, List.of(a, c), Map.of("L1", l1, "L2", l2, "L3", "A")));
            }
        }
        assertThat(split.total()).isEqualTo(min);
        // the L2 split to C alone costs a second delivery and loses to "all to A"
        assertThat(BidMath.assignmentTotal(lines, List.of(a, c), Map.of("L1", "A", "L2", "C", "L3", "A")))
                .isGreaterThan(BidMath.landedTotal(a));
    }

    @Test
    void deliveryOfASubsetUsesBasePlusPerLineWhenQuoted() {
        BidMath.Quote split = new BidMath.Quote("A", "A", a.lines(), 42000, 25200L,
                Map.of("L1", 9000L, "L2", 1000L, "L3", 6800L), 94.5, 2, true);
        assertThat(BidMath.delivery(split, Set.of("L2"))).isEqualTo(26200);
        assertThat(BidMath.delivery(split, null)).isEqualTo(42000);
        // without the split: total × (0,6 + 0,4 × value share)
        assertThat(BidMath.delivery(a, Set.of("L2"))).isEqualTo(Math.round(42000 * (0.6 + 0.4 * 125000.0 / 1260000)));
    }

    @Test
    void planOrdersGroupBySellerWithVatAndOverride() {
        List<Rfq.PlanLine> plan = List.of(new Rfq.PlanLine("L1", "A", BigDecimal.valueOf(400), null),
                new Rfq.PlanLine("L2", "C", BigDecimal.valueOf(100), null),
                new Rfq.PlanLine("L3", "A", BigDecimal.valueOf(30), null));
        List<BidMath.PlanOrder> orders = BidMath.planOrders(lines, List.of(a, c), plan, Map.of("C", 26000L));
        assertThat(orders).hasSize(2);
        BidMath.PlanOrder first = orders.getFirst();
        assertThat(first.sellerId()).isEqualTo("A");
        assertThat(first.goods()).isEqualTo(688_000 + 447_000);
        BidMath.PlanOrder second = orders.get(1);
        assertThat(second.delivery()).isEqualTo(26000);
        assertThat(second.gross()).isEqualTo(second.net() + Cents.vat(second.net(), 23));
    }

    @Test
    void defaultPlanTotalAssignsEveryLineToTheBestWholeBid() {
        List<Rfq.PlanLine> plan = BidMath.defaultPlan(lines, List.of(a, b, c), "Total");
        assertThat(plan).extracting(Rfq.PlanLine::sellerId).containsOnly("A");
        assertThat(plan).hasSize(3);
    }

    @Test
    void estimatorSplitsTheQuoteIntoBaseAndPerLineParts() {
        Bid.Delivery d = DeliveryEstimator.quote("Szczecin", "Gdynia", List.of(
                new DeliveryEstimator.LineValue("L1", 680_000), new DeliveryEstimator.LineValue("L2", 183_600)));
        long perLine = d.perLine().values().stream().mapToLong(Cents::of).sum();
        assertThat(Cents.of(d.base()) + perLine).isEqualTo(Cents.of(d.total()));
        assertThat(d.pallets()).isEqualTo(2);
        assertThat(d.distanceKm()).isBetween(250, 400);
        assertThat(DeliveryEstimator.distanceKm("Poznań", "60-104 Poznań")).isEqualTo(12);
    }
}
