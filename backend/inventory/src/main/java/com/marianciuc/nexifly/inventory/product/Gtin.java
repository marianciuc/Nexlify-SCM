package com.marianciuc.nexifly.inventory.product;

/** GS1 GTIN-8/12/13/14 validation for company products. */
public final class Gtin {

    private Gtin() {
    }

    /** Length 8, 12, 13 or 14, digits only, correct mod-10 check digit (weights 3,1,3,… from the right). */
    public static boolean isValid(String code) {
        if (code == null || !code.matches("\\d{8}|\\d{12}|\\d{13}|\\d{14}")) {
            return false;
        }
        int sum = 0;
        for (int i = code.length() - 2, pos = 0; i >= 0; i--, pos++) {
            sum += (code.charAt(i) - '0') * (pos % 2 == 0 ? 3 : 1);
        }
        return (10 - sum % 10) % 10 == code.charAt(code.length() - 1) - '0';
    }
}
