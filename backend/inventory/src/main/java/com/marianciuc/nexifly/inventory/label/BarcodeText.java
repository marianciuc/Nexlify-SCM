package com.marianciuc.nexifly.inventory.label;

import java.text.Normalizer;

/** Barcode payloads: Code 128 carries ASCII only, EAN-13 digits only. */
public final class BarcodeText {

    private BarcodeText() {
    }

    /** NFD-normalised, combining marks stripped, {@code Ł→L}, {@code ł→l}, everything outside ASCII 32–126 dropped. */
    public static String code128(String text) {
        if (text == null) {
            return "";
        }
        String folded = Normalizer.normalize(text.replace('Ł', 'L').replace('ł', 'l'), Normalizer.Form.NFD);
        StringBuilder out = new StringBuilder(folded.length());
        for (int i = 0; i < folded.length(); i++) {
            char c = folded.charAt(i);
            if (c >= 32 && c <= 126) {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** 13 digits as is, 12 digits get a leading {@code 0}, anything else is empty (caller falls back to Code 128). */
    public static String ean13(String gtin) {
        if (gtin == null) {
            return "";
        }
        String g = gtin.trim();
        if (!g.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return "";
        }
        return switch (g.length()) {
            case 13 -> g;
            case 12 -> "0" + g;
            default -> "";
        };
    }
}
