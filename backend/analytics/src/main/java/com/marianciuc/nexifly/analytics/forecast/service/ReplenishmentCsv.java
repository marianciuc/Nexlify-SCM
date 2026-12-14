package com.marianciuc.nexifly.analytics.forecast.service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ReplenishmentItem;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ReplenishmentList;

/**
 * The replenishment table as a file for a spreadsheet: UTF-8 with a byte-order mark, {@code ;} between fields, dots as
 * decimal separators, one Polish header per item field in item order, CRLF lines, at most {@link #MAX_ROWS} rows. A
 * text that a spreadsheet would read as a formula is prefixed with an apostrophe.
 */
public final class ReplenishmentCsv {

    public static final int MAX_ROWS = 10_000;

    /** Headers in the order of {@link ReplenishmentItem}'s fields (the supplier is its name). */
    static final List<String> HEADERS = List.of("ID produktu", "SKU", "Nazwa", "Jednostka", "Status", "Klasa popytu",
            "Metoda", "Sprzedaż tyg. (4 tyg.)", "Sprzedaż tyg. (13 tyg.)", "Prognoza tygodniowa", "WAPE",
            "Powód braku WAPE", "Jakość prognozy", "Czas dostawy (dni)", "Źródło czasu dostawy",
            "Zapas bezpieczeństwa", "Punkt zamówienia", "Obecny punkt zamówienia", "Dostępne", "W zamówieniach",
            "Do zamówienia", "Zasięg (tyg.)", "Nadwyżka (szt.)", "Wartość nadwyżki", "Ocena zakupów",
            "Kupiono 26 tyg.", "Sprzedano 26 tyg.", "Dostawca", "Magazyn (ID)");

    private ReplenishmentCsv() {
    }

    /** True when the list has more rows than the file carries. */
    public static boolean truncated(ReplenishmentList list) {
        return list.items().size() > MAX_ROWS;
    }

    public static byte[] write(ReplenishmentList list) {
        StringBuilder out = new StringBuilder("﻿");
        out.append(String.join(";", HEADERS)).append("\r\n");
        list.items().stream().limit(MAX_ROWS).forEach(i -> out.append(String.join(";", row(i))).append("\r\n"));
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static List<String> row(ReplenishmentItem i) {
        List<String> f = new ArrayList<>(HEADERS.size());
        f.add(text(i.productId()));
        f.add(text(i.sku()));
        f.add(text(i.name()));
        f.add(text(i.unit()));
        f.add(text(i.status()));
        f.add(text(i.demandClass()));
        f.add(text(i.method()));
        f.add(number(i.velocity4w()));
        f.add(number(i.velocity13w()));
        f.add(number(i.forecastWeekly()));
        f.add(number(i.wape()));
        f.add(text(i.wapeReason()));
        f.add(text(i.wapeQuality()));
        f.add(number(i.leadTimeDays()));
        f.add(text(i.leadTimeSource()));
        f.add(number(i.safetyStock()));
        f.add(number(i.reorderPoint()));
        f.add(number(i.currentRopTotal()));
        f.add(number(i.available()));
        f.add(number(i.onOrder()));
        f.add(number(i.suggestedQty()));
        f.add(number(i.coverWeeks()));
        f.add(number(i.excessQty()));
        f.add(text(i.excessValue()));
        f.add(text(i.purchaseVerdict()));
        f.add(number(i.purchased26w()));
        f.add(number(i.sold26w()));
        f.add(text(i.supplier() == null ? null : i.supplier().name()));
        f.add(text(i.warehouseId()));
        return f;
    }

    private static String number(Number n) {
        if (n == null) {
            return "";
        }
        return n instanceof Double d ? BigDecimal.valueOf(d).stripTrailingZeros().toPlainString() : n.toString();
    }

    private static String text(String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        String safe = switch (s.charAt(0)) {
            case '=', '+', '-', '@', '\t', '\r' -> "'" + s;
            default -> s;
        };
        if (safe.indexOf(';') >= 0 || safe.indexOf('"') >= 0 || safe.indexOf('\n') >= 0
                || safe.indexOf('\r') >= 0) {
            return '"' + safe.replace("\"", "\"\"") + '"';
        }
        return safe;
    }
}
