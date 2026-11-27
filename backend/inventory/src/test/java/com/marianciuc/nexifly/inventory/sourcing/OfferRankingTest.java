package com.marianciuc.nexifly.inventory.sourcing;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.OfferTier;
import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.ProductOffer;
import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.SellerSummary;

/** T-SRC-03 (vault 39 §2.2): landed-cost ranking across sellers, S_s < 40 excluded, date filter, partial last. */
class OfferRankingTest {

    static final LocalDate MON = LocalDate.parse("2026-11-30");

    static ProductOffer offer(String id, int score, int stock, String price) {
        return new ProductOffer(id, "mp-klej", new SellerSummary("s-" + id, "Seller " + id, "", "", score, 10, true),
                "ACTIVE", List.of(new OfferTier(1, price)), "bazowa", 1, 1, stock, "worek", MON.toString(), 25,
                null, null, null, null, null, null, null);
    }

    static OfferRanking.Candidate candidate(ProductOffer o, String delivery, LocalDate eta) {
        return new OfferRanking.Candidate(o, new BigDecimal(o.tiers().getFirst().unitPrice()), "bazowa",
                delivery == null ? null : new BigDecimal(delivery), false, eta, null);
    }

    @Test
    void workedExampleOfNote39RanksTheCheaperLandedOfferFirst() {
        // A: (120 × 17,90 + 596,27) / 120 = 22,87; B: (120 × 17,50 + 780,00) / 120 = 24,00
        OfferRanking.Result r = OfferRanking.rank(List.of(
                candidate(offer("B", 80, 500, "17.50"), "780.00", MON),
                candidate(offer("A", 90, 500, "17.90"), "596.27", MON)), 120, null);

        assertThat(r.ranked()).extracting(x -> x.candidate().offer().id()).containsExactly("A", "B");
        assertThat(r.ranked().get(0).landedUnit()).isEqualByComparingTo("22.87");
        assertThat(r.ranked().get(0).landedTotal()).isEqualByComparingTo("2744.27");
        assertThat(r.ranked().get(1).landedUnit()).isEqualByComparingTo("24.00");
        assertThat(r.ranked().get(0).rank()).isEqualTo(1);
        assertThat(r.excluded()).isEmpty();
    }

    @Test
    void lowReliabilityAndLateSellersAreExcludedAndPartialStockGoesLast() {
        OfferRanking.Result r = OfferRanking.rank(List.of(
                candidate(offer("A", 90, 500, "17.90"), "596.27", MON),
                candidate(offer("LOW", 39, 500, "10.00"), "100.00", MON),          // S_s < 40
                candidate(offer("LATE", 95, 500, "11.00"), "100.00", MON.plusDays(5)),
                candidate(offer("PART", 95, 50, "12.00"), "100.00", MON)),          // 50 < 120: partial
                120, MON.plusDays(1));

        assertThat(r.ranked()).extracting(x -> x.candidate().offer().id()).containsExactly("A", "PART");
        assertThat(r.ranked().get(1).partial()).isTrue();
        assertThat(r.excluded()).extracting(OfferRanking.Excluded::offerId, OfferRanking.Excluded::reason)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("LOW", OfferRanking.LOW_RELIABILITY),
                        org.assertj.core.groups.Tuple.tuple("LATE", OfferRanking.DATE_UNREACHABLE));
    }

    @Test
    void withoutQuotesTheGoodsPriceAloneRanksAndErrorsAreExcluded() {
        OfferRanking.Result r = OfferRanking.rank(List.of(
                candidate(offer("A", 90, 500, "17.90"), null, MON),
                candidate(offer("B", 80, 500, "17.50"), null, MON),
                new OfferRanking.Candidate(offer("Q", 90, 500, "1.00"), new BigDecimal("1.00"), "bazowa", null, false,
                        MON, "OFFER_QTY_RULE")), 120, null);
        assertThat(r.ranked()).extracting(x -> x.candidate().offer().id()).containsExactly("B", "A");
        assertThat(r.ranked().getFirst().landedUnit()).isEqualByComparingTo("17.50");
        assertThat(r.excluded()).singleElement().satisfies(e -> assertThat(e.reason()).isEqualTo("OFFER_QTY_RULE"));
    }
}
