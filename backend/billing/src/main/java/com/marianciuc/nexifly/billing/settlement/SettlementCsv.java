package com.marianciuc.nexifly.billing.settlement;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Semicolon-separated CSV for spreadsheets in the Polish locale (decision 17): UTF-8 with a BOM, CRLF, amounts already
 * formatted by the caller with a dot and two decimals. A field is quoted when it holds {@code ;}, {@code "} or a line
 * break; a text whose first non-blank character is {@code = + - @}, or that starts with a tab or a CR, gets a leading apostrophe so a spreadsheet does not run
 * it as a formula (settlement amounts are never negative, so no number is touched).
 */
public final class SettlementCsv {

    private static final String BOM = "﻿";
    private static final String EOL = "\r\n";

    private SettlementCsv() {
    }

    public static byte[] write(List<String> header, List<List<String>> rows) {
        StringBuilder out = new StringBuilder(BOM);
        line(out, header);
        for (List<String> row : rows) {
            line(out, row);
        }
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void line(StringBuilder out, List<String> fields) {
        for (int i = 0; i < fields.size(); i++) {
            if (i > 0) {
                out.append(';');
            }
            out.append(field(fields.get(i)));
        }
        out.append(EOL);
    }

    static String field(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String lead = value.stripLeading();
        boolean formula = "\t\r".indexOf(value.charAt(0)) >= 0
                || !lead.isEmpty() && "=+-@".indexOf(lead.charAt(0)) >= 0;
        String text = formula ? "'" + value : value;
        if (text.indexOf(';') >= 0 || text.indexOf('"') >= 0 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
            return '"' + text.replace("\"", "\"\"") + '"';
        }
        return text;
    }
}
