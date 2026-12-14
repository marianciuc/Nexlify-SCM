package com.marianciuc.nexifly.inventory.moderation;

/** GS1 GTIN-8/12/13/14 helpers (vault 33 C1, frontend {@code catalog/gtin.ts}). */
public final class Gtin {

    private Gtin() {
    }

    /** Whitespace removed; null → "". */
    public static String normalize(String raw) {
        return raw == null ? "" : raw.replaceAll("\\s+", "");
    }

    /** Length 8/12/13/14, digits only and a valid mod-10 check digit (weights 3,1,3,… from the right). */
    public static boolean isValid(String raw) {
        String code = normalize(raw);
        if (!code.matches("\\d{8}|\\d{12}|\\d{13}|\\d{14}")) {
            return false;
        }
        int check = code.charAt(code.length() - 1) - '0';
        return checkDigit(code.substring(0, code.length() - 1)) == check;
    }

    /** Check digit for the body (all digits except the check digit). */
    public static int checkDigit(String body) {
        int sum = 0;
        for (int i = body.length() - 1, pos = 0; i >= 0; i--, pos++) {
            int digit = body.charAt(i) - '0';
            sum += digit * (pos % 2 == 0 ? 3 : 1);
        }
        return (10 - sum % 10) % 10;
    }
}
