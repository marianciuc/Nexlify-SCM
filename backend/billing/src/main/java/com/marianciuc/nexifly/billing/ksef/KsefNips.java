package com.marianciuc.nexifly.billing.ksef;

import java.util.Locale;

/** Polish NIP helpers shared by the settings and the invoice party checks. Pure. */
public final class KsefNips {

    private static final int[] WEIGHTS = {6, 5, 7, 2, 3, 4, 5, 6, 7};
    /** {@code etd:TNrNIP}: digits 2 and 3 are not both zero. */
    private static final String PATTERN = "[1-9]((\\d[1-9])|([1-9]\\d))\\d{7}";

    private KsefNips() {
    }

    /** The NIP without spaces, dashes and a leading {@code PL}; blank or null gives null. */
    public static String digits(String raw) {
        if (raw == null) {
            return null;
        }
        String n = raw.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
        if (n.startsWith("PL")) {
            n = n.substring(2);
        }
        return n.isEmpty() ? null : n;
    }

    /** 10 digits matching {@code TNrNIP} whose check digit is Σ weight × digit mod 11 (10 is never issued). */
    public static boolean valid(String digits) {
        if (digits == null || !digits.matches(PATTERN)) {
            return false;
        }
        int sum = 0;
        for (int i = 0; i < 9; i++) {
            sum += WEIGHTS[i] * (digits.charAt(i) - '0');
        }
        return sum % 11 == digits.charAt(9) - '0';
    }
}
