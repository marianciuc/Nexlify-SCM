package com.marianciuc.nexifly.inventory.trade.report;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Semicolon-separated CSV for spreadsheets (Polish locale): UTF-8 with a BOM, decimal point, fields quoted when they
 * contain {@code ;}, {@code "} or a line break. A text field that starts with {@code = + - @}, a tab or a CR is
 * prefixed with an apostrophe so that a spreadsheet does not run it as a formula; numbers are written as plain numbers.
 */
public final class CsvWriter {

    private static final String BOM = "﻿";
    private static final String EOL = "\r\n";

    private CsvWriter() {
    }

    public static byte[] write(List<String> header, List<List<Object>> rows) {
        StringBuilder out = new StringBuilder(BOM);
        line(out, header.stream().map(h -> (Object) h).toList());
        for (List<Object> row : rows) {
            line(out, row);
        }
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void line(StringBuilder out, List<Object> fields) {
        for (int i = 0; i < fields.size(); i++) {
            if (i > 0) {
                out.append(';');
            }
            out.append(field(fields.get(i)));
        }
        out.append(EOL);
    }

    static String field(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof BigDecimal d) {
            return d.toPlainString();
        }
        if (value instanceof Number n) {
            return n.toString();
        }
        String text = value.toString();
        if (!text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0) {
            text = "'" + text;
        }
        if (text.indexOf(';') >= 0 || text.indexOf('"') >= 0 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
            return '"' + text.replace("\"", "\"\"") + '"';
        }
        return text;
    }
}
