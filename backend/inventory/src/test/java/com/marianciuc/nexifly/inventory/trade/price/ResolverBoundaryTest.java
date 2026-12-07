package com.marianciuc.nexifly.inventory.trade.price;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.inventory.trade.price.PriceResolver.Resolved;
import com.marianciuc.nexifly.inventory.trade.price.PriceResolver.ResolveInput;
import com.marianciuc.nexifly.inventory.trade.price.PriceResolver.Tier;

/** The price order of design 5.3 at its boundaries; pure, no I/O. */
class ResolverBoundaryTest {

    static final LocalDate TODAY = LocalDate.of(2026, 6, 15);

    static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    static Tier tier(int minQty, String price, LocalDate from, LocalDate to) {
        return new Tier(minQty, d(price), from, to);
    }

    static Resolved resolve(int qty, String discount, List<Tier> individual, List<Tier> list, String base) {
        return PriceResolver.resolve(new ResolveInput(TODAY, qty, d(discount), individual, list,
                base == null ? null : d(base)));
    }

    @Test
    void quantityEqualToMinQtyUsesThatTier() {
        Resolved r = resolve(10, "0", List.of(), List.of(tier(1, "5", null, null), tier(10, "4", null, null)), null);
        assertThat(r.unitNetPrice()).isEqualByComparingTo("4");
        assertThat(r.priceSource()).isEqualTo("PRICE_LIST");
    }

    @Test
    void quantityOneBelowMinQtyUsesLowerTier() {
        Resolved r = resolve(9, "0", List.of(), List.of(tier(1, "5", null, null), tier(10, "4", null, null)), null);
        assertThat(r.unitNetPrice()).isEqualByComparingTo("5");
    }

    @Test
    void individualPriceValidToTodayStillApplies() {
        Resolved r = resolve(1, "0", List.of(tier(1, "3", null, TODAY)), List.of(tier(1, "5", null, null)), "9");
        assertThat(r.priceSource()).isEqualTo("INDIVIDUAL");
        assertThat(r.unitNetPrice()).isEqualByComparingTo("3");
    }

    @Test
    void individualPriceValidToYesterdayFallsBackToPriceList() {
        Resolved r = resolve(1, "0", List.of(tier(1, "3", null, TODAY.minusDays(1))), List.of(tier(1, "5", null, null)),
                "9");
        assertThat(r.priceSource()).isEqualTo("PRICE_LIST");
        assertThat(r.unitNetPrice()).isEqualByComparingTo("5");
    }

    @Test
    void individualPriceNotYetValidIsSkipped() {
        Resolved r = resolve(1, "0", List.of(tier(1, "3", TODAY.plusDays(1), null)), List.of(), "9");
        assertThat(r.priceSource()).isEqualTo("BASE");
    }

    @Test
    void priceListNotYetValidIsSkippedToBase() {
        Resolved r = resolve(1, "0", List.of(), List.of(tier(1, "5", TODAY.plusDays(1), null)), "9");
        assertThat(r.priceSource()).isEqualTo("BASE");
        assertThat(r.unitNetPrice()).isEqualByComparingTo("9");
    }

    @Test
    void individualPriceIgnoresCounterpartyDiscount() {
        Resolved r = resolve(1, "10", List.of(tier(1, "10.0000", null, null)), List.of(), null);
        assertThat(r.unitNetPrice()).isEqualTo(d("10.0000"));
        assertThat(r.priceSource()).isEqualTo("INDIVIDUAL");
        assertThat(r.discountPct()).isEqualByComparingTo("0");
    }

    @Test
    void priceListGets10PercentDiscount() {
        Resolved r = resolve(1, "10", List.of(), List.of(tier(1, "10.0000", null, null)), null);
        assertThat(r.unitNetPrice()).isEqualTo(d("9.0000"));
        assertThat(r.priceSource()).isEqualTo("PRICE_LIST");
        assertThat(r.discountPct()).isEqualByComparingTo("10");
    }

    @Test
    void baseGets10PercentDiscount() {
        Resolved r = resolve(1, "10", List.of(), List.of(), "10");
        assertThat(r.unitNetPrice()).isEqualTo(d("9.0000"));
        assertThat(r.priceSource()).isEqualTo("BASE");
    }

    @Test
    void discountRoundsHalfEvenToFourDecimals() {
        // 0.0005 * 0.5 = 0.00025 -> 0.0002 (half even)
        Resolved r = resolve(1, "50", List.of(), List.of(), "0.0005");
        assertThat(r.unitNetPrice()).isEqualTo(d("0.0002"));
    }

    @Test
    void nothingFoundIsManualWithNullPrice() {
        Resolved r = resolve(1, "10", List.of(), List.of(), null);
        assertThat(r.unitNetPrice()).isNull();
        assertThat(r.priceSource()).isEqualTo("MANUAL");
        assertThat(r.discountPct()).isEqualByComparingTo("10");
    }

    @Test
    void equalMinQtyTakesLaterValidFrom() {
        // storage allows overlapping periods with one minQty; the resolver takes the later validFrom
        Resolved r = resolve(1, "0", List.of(tier(1, "1", LocalDate.of(2026, 1, 1), null),
                tier(1, "2", LocalDate.of(2026, 3, 1), null), tier(1, "0.5", null, null)), List.of(), null);
        assertThat(r.unitNetPrice()).isEqualByComparingTo("2");
    }
}
