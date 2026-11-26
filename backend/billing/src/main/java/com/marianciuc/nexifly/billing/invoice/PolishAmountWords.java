package com.marianciuc.nexifly.billing.invoice;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** "Słownie" line of a Faktura VAT: {@code 1234.50 → "jeden tysiąc dwieście trzydzieści cztery złote 50/100"}. */
public final class PolishAmountWords {

    private static final String[] UNITS = {"", "jeden", "dwa", "trzy", "cztery", "pięć", "sześć", "siedem", "osiem", "dziewięć"};
    private static final String[] TEENS = {"dziesięć", "jedenaście", "dwanaście", "trzynaście", "czternaście", "piętnaście",
            "szesnaście", "siedemnaście", "osiemnaście", "dziewiętnaście"};
    private static final String[] TENS = {"", "dziesięć", "dwadzieścia", "trzydzieści", "czterdzieści", "pięćdziesiąt",
            "sześćdziesiąt", "siedemdziesiąt", "osiemdziesiąt", "dziewięćdziesiąt"};
    private static final String[] HUNDREDS = {"", "sto", "dwieście", "trzysta", "czterysta", "pięćset", "sześćset",
            "siedemset", "osiemset", "dziewięćset"};
    private static final String[][] GROUPS = {
            {"złoty", "złote", "złotych"},
            {"tysiąc", "tysiące", "tysięcy"},
            {"milion", "miliony", "milionów"},
            {"miliard", "miliardy", "miliardów"}};

    private PolishAmountWords() {
    }

    public static String of(BigDecimal amount) {
        BigDecimal abs = amount.abs().setScale(2, RoundingMode.HALF_UP);
        long zloty = abs.longValue();
        int grosze = abs.remainder(BigDecimal.ONE).movePointRight(2).intValue();
        String words = zloty == 0 ? "zero złotych" : spell(zloty);
        return (amount.signum() < 0 ? "minus " : "") + words + " " + "%02d/100".formatted(grosze);
    }

    private static String spell(long value) {
        int chunk0 = (int) (value % 1000);
        StringBuilder out = new StringBuilder();
        long rest = value / 1000;
        for (int group = 1; rest > 0 && group < GROUPS.length; group++, rest /= 1000) {
            int chunk = (int) (rest % 1000);
            if (chunk == 0) {
                continue;
            }
            String noun = GROUPS[group][form(chunk)];
            out.insert(0, (chunk == 1 ? noun : chunk(chunk) + " " + noun) + " ");
        }
        out.append(chunk(chunk0)).append(' ');
        String currency = value == 1 ? GROUPS[0][0] : chunk0 == 1 ? GROUPS[0][2] : GROUPS[0][form(chunk0)];
        return (out + currency).trim().replaceAll(" +", " ");
    }

    private static String chunk(int n) {
        StringBuilder sb = new StringBuilder();
        sb.append(HUNDREDS[n / 100]).append(' ');
        int rest = n % 100;
        if (rest >= 10 && rest < 20) {
            sb.append(TEENS[rest - 10]);
        } else {
            sb.append(TENS[rest / 10]).append(' ').append(UNITS[rest % 10]);
        }
        return sb.toString().trim().replaceAll(" +", " ");
    }

    /** 0: 1 (złoty / tysiąc), 1: 2–4 except 12–14, 2: everything else. */
    private static int form(int n) {
        if (n == 1) {
            return 0;
        }
        int lastTwo = n % 100;
        int last = n % 10;
        if (last >= 2 && last <= 4 && !(lastTwo >= 12 && lastTwo <= 14)) {
            return 1;
        }
        return 2;
    }
}
