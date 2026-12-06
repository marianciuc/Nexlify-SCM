package com.marianciuc.nexifly.inventory.partner;

/** Polish tax id (NIP): ten digits whose weighted sum (6 5 7 2 3 4 5 6 7) mod 11 equals the last digit. */
public final class Nip {

    private static final int[] WEIGHTS = {6, 5, 7, 2, 3, 4, 5, 6, 7};

    private Nip() {
    }

    public static boolean isValid(String nip) {
        if (nip == null || nip.length() != 10) {
            return false;
        }
        int sum = 0;
        for (int i = 0; i < 10; i++) {
            char c = nip.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
            if (i < 9) {
                sum += (c - '0') * WEIGHTS[i];
            }
        }
        int check = sum % 11;
        return check != 10 && check == nip.charAt(9) - '0';
    }

    /** Digits only, without a leading {@code PL}; null for a blank value. */
    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String v = raw.replaceAll("[\\p{Z}\\s]", "");
        if (v.regionMatches(true, 0, "PL", 0, 2)) {
            v = v.substring(2);
        }
        v = v.replace("-", "");
        return v.isEmpty() ? null : v;
    }
}
