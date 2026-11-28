package com.marianciuc.nexifly.rfq.domain;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Value rules of the RFQ aggregates (note 23 §2, §4): money arithmetic, score weights, bid lines with substitutes
 * (T-RFQ-02), bid/counter expiry (T-RFQ-01, T-RFQ-08) and the comparison edge cases of {@link BidMath} (T-RFQ-03,
 * T-RFQ-07).
 */
class RfqDomainRulesTest {

    static final Instant NOW = Instant.parse("2026-11-26T10:00:00Z");

    @Nested
    class Money {

        @ParameterizedTest(name = "Cents.of(\"{0}\") = {1}")
        @CsvSource(value = {"17.20|1720", "' 17,205 '|1721", "0|0", "abc|0", "''|0", "NULL|0",
                "99999999999999999999|0"}, delimiter = '|', nullValues = "NULL")
        void parsesDecimalStringsLeniently(String value, long cents) {
            assertThat(Cents.of(value)).isEqualTo(cents);
        }

        @Test
        void bigDecimalAndFormatting() {
            assertThat(Cents.of((BigDecimal) null)).isZero();
            assertThat(Cents.of(new BigDecimal("3.335"))).isEqualTo(334);
            assertThat(Cents.str(-5)).isEqualTo("-0.05");
        }

        @ParameterizedTest(name = "normalize(\"{0}\") = {1}")
        @CsvSource(value = {"12|12.00", "12,345|12.35", "-1|NULL", "x|NULL", "' '|NULL", "NULL|NULL"},
                delimiter = '|', nullValues = "NULL")
        void normalizeKeepsNonNegativeNumbersOnly(String value, String expected) {
            assertThat(Cents.normalize(value)).isEqualTo(expected);
        }

        @Test
        void timesAndVatRoundToWholeGrosze() {
            assertThat(Cents.times(1999, new BigDecimal("2.5"))).isEqualTo(4998);
            assertThat(Cents.times(1999, null)).isZero();
            assertThat(Cents.vat(10_001, 23)).isEqualTo(2300);
        }
    }

    @Nested
    class Weights {

        @Test
        void defaultsAreValid() {
            assertThat(Rfq.Weights.defaults().valid()).isTrue();
        }

        @ParameterizedTest(name = "{0}/{1}/{2}/{3} → {4}")
        @CsvSource({"0.7,0.15,0.15,0.1,false", "1.2,-0.1,0,-0.1,false", "1.1,0,-0.1,0,false",
                "1.1,0,0,-0.1,false", "-0.1,0.5,0.5,0.1,false", "0.25,0.25,0.25,0.25,true", "0.333,0.333,0.334,0,true"})
        void mustSumToOneWithoutNegativeParts(double price, double lead, double completeness, double reliability,
                                              boolean valid) {
            assertThat(new Rfq.Weights(price, lead, completeness, reliability).valid()).isEqualTo(valid);
        }
    }

    @Nested
    class Aggregates {

        @Test
        void tenderActiveStatesAndLineLookup() {
            Rfq rfq = new Rfq();
            Rfq.RfqLine l = new Rfq.RfqLine();
            l.setId("L1");
            rfq.getLines().add(l);
            assertThat(rfq.line("L1")).isSameAs(l);
            assertThat(rfq.line("L9")).isNull();
            assertThat(rfq.inActiveState()).isFalse(); // DRAFT
            for (String s : List.of(Rfq.PUBLISHED, Rfq.CLOSED, Rfq.NEGOTIATING)) {
                rfq.setStatus(s);
                assertThat(rfq.inActiveState()).as(s).isTrue();
            }
            rfq.setStatus(Rfq.AWARDED);
            assertThat(rfq.inActiveState()).isFalse();
            assertThat(l.descriptive()).isFalse();
            l.setSource("DESCRIPTIVE");
            assertThat(l.descriptive()).isTrue();
        }

        @Test
        void bidLineUsesTheSubstitutePriceAndOfferOnlyWhenGiven() {
            Bid.Line line = new Bid.Line();
            line.setUnitPrice("10.00");
            line.setOfferId("o-1");
            assertThat(line.effectivePrice()).isEqualTo("10.00");
            assertThat(line.effectiveOfferId()).isEqualTo("o-1");
            line.setSubstitute(new Bid.Substitute(null, "Folia 20", "FS-20", "cheaper", null));
            assertThat(line.effectivePrice()).isEqualTo("10.00");
            assertThat(line.effectiveOfferId()).isEqualTo("o-1");
            line.setSubstitute(new Bid.Substitute("o-2", "Folia 20", "FS-20", "cheaper", "9.00"));
            assertThat(line.effectivePrice()).isEqualTo("9.00");
            assertThat(line.effectiveOfferId()).isEqualTo("o-2");
        }

        @Test
        void bidLineIsOfferedOnlyWithAPositiveQuantityAndNotSkipped() {
            Bid.Line line = new Bid.Line();
            assertThat(line.offered()).isFalse();
            line.setQuantity(null);
            assertThat(line.offered()).isFalse();
            line.setQuantity(BigDecimal.TEN);
            assertThat(line.offered()).isTrue();
            line.setSkipped(true);
            assertThat(line.offered()).isFalse();
        }

        @Test
        void bidExpiryAndLeadTime() {
            Bid bid = new Bid();
            assertThat(bid.expiredAt(NOW)).isFalse();
            assertThat(bid.leadTimeDays()).isZero();
            bid.setValidUntil(NOW);
            assertThat(bid.expiredAt(NOW)).isTrue();
            bid.setValidUntil(NOW.plusSeconds(1));
            assertThat(bid.expiredAt(NOW)).isFalse();
            bid.setStatus(Bid.EXPIRED);
            assertThat(bid.expiredAt(NOW)).isTrue();
            Bid.Line a = new Bid.Line();
            a.setRfqLineId("L1");
            a.setQuantity(BigDecimal.ONE);
            a.setLeadTimeDays(3);
            Bid.Line skipped = new Bid.Line();
            skipped.setRfqLineId("L2");
            skipped.setLeadTimeDays(9);
            bid.setLines(new ArrayList<>(List.of(a, skipped)));
            assertThat(bid.leadTimeDays()).isEqualTo(3);
            assertThat(bid.line("L2")).isSameAs(skipped);
            assertThat(bid.line("L3")).isNull();
        }

        @Test
        void counterIsOpenOnlyBeforeItsDueTime() {
            Counter c = new Counter();
            c.setDueAt(NOW.plusSeconds(60));
            assertThat(c.openAt(NOW)).isTrue();
            assertThat(c.openAt(NOW.plusSeconds(60))).isFalse();
            c.setStatus(Counter.ANSWERED);
            assertThat(c.openAt(NOW)).isFalse();
        }

        @Test
        void companyDisplayNameAndNewSellerReliability() {
            UUID id = UUID.fromString("12345678-0000-0000-0000-000000000000");
            Directory.Company unknown = Directory.Company.unknown(id);
            assertThat(unknown.displayName()).isEqualTo("Firma 12345678");
            assertThat(unknown.reliabilityOrNew()).isEqualTo(Directory.NEW_SELLER_RELIABILITY);
            Directory.Company nullName = new Directory.Company(id, null, null, null, null, false, true, true, false,
                    55.0, null, null, null, false, List.of(), null, null, null, null);
            assertThat(nullName.displayName()).isEqualTo("Firma 12345678");
            assertThat(nullName.reliabilityOrNew()).isEqualTo(55.0);
            assertThat(new Directory.Offer(id, id, id, "S", "ACTIVE", null, null, null, null).active()).isTrue();
            assertThat(new Directory.Offer(id, id, id, "S", "PAUSED", null, null, null, null).active()).isFalse();
        }
    }

    @Nested
    class Comparison {

        BidMath.LineRef line(String id, int qty, String target) {
            return new BidMath.LineRef(id, BigDecimal.valueOf(qty), target);
        }

        BidMath.QuoteLine ql(String id, long price, int qty) {
            return new BidMath.QuoteLine(id, price, BigDecimal.valueOf(qty), false);
        }

        BidMath.Quote quote(String seller, long delivery, int lead, boolean awardable, BidMath.QuoteLine... lines) {
            return new BidMath.Quote(seller, seller, List.of(lines), delivery, null, null, 80, lead, awardable);
        }

        @Test
        void zeroQuantityLinesAreNotOffered() {
            BidMath.Quote q = quote("A", 1000, 1, true, ql("L1", 100, 0), ql("L2", 100, 2));
            assertThat(q.line("L1")).isNull();
            assertThat(q.line("L2")).isNotNull();
            assertThat(BidMath.delivery(q, Set.of("L1"))).isZero();
            assertThat(BidMath.delivery(q, Set.of("L2"))).isEqualTo(1000); // all offered lines → quoted total
        }

        @Test
        void landedUnitWithoutGoodsKeepsThePriceAndDeliveryShareOfFreeGoodsIsTheBase() {
            BidMath.Quote free = quote("A", 1000, 1, true, ql("L1", 0, 2), ql("L2", 0, 3));
            assertThat(BidMath.landedUnit(free, free.line("L1"))).isZero();
            assertThat(BidMath.delivery(free, Set.of("L1"))).isEqualTo(600);
            BidMath.Quote zeroGoods = quote("B", 1000, 1, true, ql("L1", 0, 0));
            assertThat(BidMath.landedUnit(zeroGoods, ql("L1", 500, 1))).isEqualTo(500);
        }

        @Test
        void partialQuantityIsNotAFullBid() {
            List<BidMath.LineRef> lines = List.of(line("L1", 10, null));
            assertThat(BidMath.isFull(lines, quote("A", 0, 1, true, ql("L1", 100, 9)))).isFalse();
            assertThat(BidMath.isFull(lines, quote("A", 0, 1, true, ql("L1", 100, 10)))).isTrue();
            assertThat(BidMath.isFull(lines, quote("A", 0, 1, true))).isFalse();
            assertThat(BidMath.targetTotal(List.of(line("L1", 10, "1.50"), line("L2", 3, null)))).isEqualTo(1500);
        }

        @Test
        void scoresIgnoreNonAwardableBidsForTheBenchmarkAndHandleEmptyInput() {
            List<BidMath.LineRef> lines = List.of(line("L1", 10, null), line("L2", 10, null));
            BidMath.Quote cheapButExpired = quote("X", 0, 1, false, ql("L1", 1, 10));
            BidMath.Quote a = quote("A", 0, 0, true, ql("L1", 100, 10));
            BidMath.Quote free = quote("F", 0, 2, true, ql("L2", 0, 10));
            Map<String, Integer> scores = BidMath.scores(lines, List.of(cheapButExpired, a, free),
                    new Rfq.Weights(1, 0, 0, 0));
            // A is the best awardable price on L1 (the expired bid does not lower the benchmark), quotes 1 of 2 lines
            assertThat(scores.get("A")).isEqualTo(100);
            assertThat(scores.get("F")).isZero(); // zero landed price → ratio 0
            assertThat(BidMath.scores(List.of(), List.of(a), Rfq.Weights.defaults()).get("A")).isEqualTo(8);
            Map<String, Integer> lead = BidMath.scores(lines, List.of(a, free), new Rfq.Weights(0, 1, 0, 0));
            assertThat(lead).containsEntry("A", 0).containsEntry("F", 100);
        }

        @Test
        void bestSplitIsNullWhenNobodyQuotesAndSkipsUnquotedLines() {
            List<BidMath.LineRef> lines = List.of(line("L1", 1, null), line("L2", 1, null));
            assertThat(BidMath.bestSplit(lines, List.of(quote("A", 0, 1, false, ql("L1", 100, 1))))).isNull();
            BidMath.Split split = BidMath.bestSplit(lines, List.of(quote("A", 100, 1, true, ql("L2", 100, 1))));
            assertThat(split.assignment()).containsExactly(Map.entry("L2", "A"));
            assertThat(split.total()).isEqualTo(200);
        }

        @Test
        void bestSplitIsGreedyByLandedUnitBeyondTheCombinationLimit() {
            // 7 lines × 5 sellers = 78 125 combinations > 50 000
            List<BidMath.LineRef> lines = IntStream.rangeClosed(1, 7).mapToObj(i -> line("L" + i, 1, null)).toList();
            List<BidMath.Quote> quotes = IntStream.rangeClosed(1, 5).mapToObj(s -> new BidMath.Quote("S" + s, "S" + s,
                    lines.stream().map(l -> ql(l.id(), 1000 + (s == 3 && l.id().equals("L4") ? -500 : s * 10L), 1))
                            .toList(), 0, null, null, 80, 1, true)).toList();
            BidMath.Split split = BidMath.bestSplit(lines, quotes);
            assertThat(split.assignment()).hasSize(7).containsEntry("L4", "S3").containsEntry("L1", "S1");
        }

        @Test
        void defaultPlanPerItemTakesTheSplitCappedAtTheOfferedQuantity() {
            List<BidMath.LineRef> lines = List.of(line("L1", 10, null), line("L2", 5, null));
            BidMath.Quote a = quote("A", 0, 1, true, ql("L1", 100, 6));
            List<Rfq.PlanLine> plan = BidMath.defaultPlan(lines, List.of(a), "PerItem");
            assertThat(plan).containsExactly(new Rfq.PlanLine("L1", "A", BigDecimal.valueOf(6), null));
            assertThat(BidMath.defaultPlan(lines, List.of(a), "Total")).isEmpty(); // no full bid
            assertThat(BidMath.defaultPlan(lines, List.of(), "PerItem")).isEmpty();
        }

        @Test
        void planOrdersSkipUnknownLinesAndSellersAndSortByLineCount() {
            List<BidMath.LineRef> lines = List.of(line("L1", 10, null), line("L2", 10, null));
            BidMath.Quote a = quote("A", 300, 1, true, ql("L1", 100, 10));
            BidMath.Quote b = quote("B", 400, 1, true, ql("L1", 100, 10), ql("L2", 100, 10));
            List<BidMath.PlanOrder> orders = BidMath.planOrders(lines, List.of(a, b), List.of(
                    new Rfq.PlanLine("L1", "A", BigDecimal.ONE, null),
                    new Rfq.PlanLine("L9", "A", BigDecimal.ONE, null),
                    new Rfq.PlanLine("L2", "A", BigDecimal.ONE, null),
                    new Rfq.PlanLine("L1", "Z", BigDecimal.ONE, null),
                    new Rfq.PlanLine("L1", "B", BigDecimal.ONE, null),
                    new Rfq.PlanLine("L2", "B", BigDecimal.ONE, null)), null);
            assertThat(orders).extracting(BidMath.PlanOrder::sellerId).containsExactly("B", "A");
            assertThat(orders.get(1).delivery()).isEqualTo(300);
            assertThat(BidMath.pct(12.345)).isEqualByComparingTo("12.3");
            assertThat(BidMath.assignmentTotal(lines, List.of(a), Map.of("L1", "Z"))).isZero();
        }

        @Test
        void estimatorHandlesUnknownCitiesNoGoodsAndManyPallets() {
            assertThat(DeliveryEstimator.distanceKm(null, "Gdynia")).isEqualTo(DeliveryEstimator.DEFAULT_KM);
            assertThat(DeliveryEstimator.distanceKm("Łódź", "Atlantis")).isEqualTo(DeliveryEstimator.DEFAULT_KM);
            Bid.Delivery none = DeliveryEstimator.quote("Kraków", "Wrocław", List.of(
                    new DeliveryEstimator.LineValue("L1", 0), new DeliveryEstimator.LineValue("L2", 0),
                    new DeliveryEstimator.LineValue("L3", 0)));
            assertThat(none.pallets()).isEqualTo(1);
            assertThat(none.perLine().values().stream().mapToLong(Cents::of).sum() + Cents.of(none.base()))
                    .isEqualTo(Cents.of(none.total()));
            Bid.Delivery truck = DeliveryEstimator.quote("Lublin", "Szczecin",
                    List.of(new DeliveryEstimator.LineValue("L1", 100 * DeliveryEstimator.PALLET_VALUE)));
            assertThat(truck.pallets()).isEqualTo(33);
        }
    }
}
