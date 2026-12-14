package com.marianciuc.nexifly.integration.fx;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;
import java.util.HashSet;
import java.util.Set;

/** Polish public holidays (days with no NBP table); used only by the MOCK source to imitate the publication calendar. */
final class PolishHolidays {

    private PolishHolidays() {
    }

    static boolean isBusinessDay(LocalDate d) {
        return d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY && !holidays(d.getYear()).contains(d);
    }

    static Set<LocalDate> holidays(int y) {
        Set<LocalDate> h = new HashSet<>();
        h.add(LocalDate.of(y, Month.JANUARY, 1));
        h.add(LocalDate.of(y, Month.JANUARY, 6));
        h.add(LocalDate.of(y, Month.MAY, 1));
        h.add(LocalDate.of(y, Month.MAY, 3));
        h.add(LocalDate.of(y, Month.AUGUST, 15));
        h.add(LocalDate.of(y, Month.NOVEMBER, 1));
        h.add(LocalDate.of(y, Month.NOVEMBER, 11));
        h.add(LocalDate.of(y, Month.DECEMBER, 24));      // Wigilia is a public holiday in Poland since 2025
        h.add(LocalDate.of(y, Month.DECEMBER, 25));
        h.add(LocalDate.of(y, Month.DECEMBER, 26));
        LocalDate easter = easter(y);
        h.add(easter);
        h.add(easter.plusDays(1));
        h.add(easter.plusDays(49));                       // Pentecost
        h.add(easter.plusDays(60));                       // Corpus Christi
        return h;
    }

    /** Anonymous Gregorian algorithm. */
    static LocalDate easter(int y) {
        int a = y % 19;
        int b = y / 100;
        int c = y % 100;
        int d = b / 4;
        int e = b % 4;
        int f = (b + 8) / 25;
        int g = (b - f + 1) / 3;
        int hh = (19 * a + b - d - g + 15) % 30;
        int i = c / 4;
        int k = c % 4;
        int l = (32 + 2 * e + 2 * i - hh - k) % 7;
        int m = (a + 11 * hh + 22 * l) / 451;
        int month = (hh + l - 7 * m + 114) / 31;
        int day = (hh + l - 7 * m + 114) % 31 + 1;
        return LocalDate.of(y, month, day);
    }
}
