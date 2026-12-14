package com.marianciuc.nexifly.users.support;

/** Polish NIP: 10 digits, check digit = Σ(d_i·w_i) mod 11 with weights 6-5-7-2-3-4-5-6-7 (vault 37 §2). */
public final class Nip {

    private static final int[] WEIGHTS = {6, 5, 7, 2, 3, 4, 5, 6, 7};

    private Nip() {
    }

    /** Strips spaces, dashes and an optional {@code PL} prefix. */
    public static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        String v = raw.trim().toUpperCase();
        if (v.startsWith("PL")) {
            v = v.substring(2);
        }
        return v.replaceAll("[\\s-]", "");
    }

    public static boolean isValid(String raw) {
        String nip = normalize(raw);
        if (!nip.matches("\\d{10}")) {
            return false;
        }
        int sum = 0;
        for (int i = 0; i < 9; i++) {
            sum += (nip.charAt(i) - '0') * WEIGHTS[i];
        }
        int check = sum % 11;
        return check != 10 && check == nip.charAt(9) - '0';
    }
}
