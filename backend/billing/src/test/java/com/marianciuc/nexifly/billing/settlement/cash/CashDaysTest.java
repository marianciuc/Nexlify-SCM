package com.marianciuc.nexifly.billing.settlement.cash;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.SortedMap;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

class CashDaysTest {

    private static final LocalDate D1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate D2 = LocalDate.of(2026, 12, 2);

    private static BigDecimal a(String v) {
        return new BigDecimal(v);
    }

    /** Spec §14.3: the final balance is positive, but 01.12 would end below zero. */
    @Test
    void backdatedWithdrawalThatEmptiesAnEarlierDayIsRefused() {
        SortedMap<LocalDate, BigDecimal> net = new TreeMap<>();
        net.put(D1, a("1500.00").subtract(a("2000.00")).subtract(a("400.00")));
        net.put(D2, a("250.00"));
        assertThat(CashDays.firstNegativeDay(a("1000.00"), net)).isEmpty();

        net.merge(D1, a("-150.00"), BigDecimal::add);
        assertThat(CashDays.firstNegativeDay(a("1000.00"), net)).contains(D1);
        assertThat(CashDays.firstShortfall(a("1000.00"), net).orElseThrow().balance()).isEqualByComparingTo("-50.00");
        // the end of the last day is 200.00: a check of the final balance only would accept it
        assertThat(a("1000.00").add(net.get(D1)).add(net.get(D2))).isEqualByComparingTo("200.00");
    }

    @Test
    void exactlyZeroIsAllowed() {
        SortedMap<LocalDate, BigDecimal> net = new TreeMap<>();
        net.put(D1, a("-1000.00"));
        assertThat(CashDays.firstNegativeDay(a("1000.00"), net)).isEmpty();
        net.put(D2, a("-0.01"));
        assertThat(CashDays.firstNegativeDay(a("1000.00"), net)).contains(D2);
    }

    /** Days without movements are not in the map and are never visited; a later recovery does not hide an earlier dip. */
    @Test
    void onlyDaysWithMovementsMatter() {
        SortedMap<LocalDate, BigDecimal> net = new TreeMap<>();
        net.put(LocalDate.of(2000, 1, 1), a("-5.00"));
        net.put(LocalDate.of(2026, 12, 7), a("100.00"));
        assertThat(CashDays.firstNegativeDay(a("0.00"), net)).contains(LocalDate.of(2000, 1, 1));
        assertThat(CashDays.firstNegativeDay(a("5.00"), net)).isEmpty();
        assertThat(CashDays.firstNegativeDay(a("0.00"), new TreeMap<>())).isEmpty();
        assertThat(CashDays.firstNegativeDay(a("-1.00"), new TreeMap<>())).isEmpty(); // no day, nothing to judge
    }
}
