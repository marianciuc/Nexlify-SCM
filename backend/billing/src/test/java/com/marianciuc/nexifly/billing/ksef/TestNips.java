package com.marianciuc.nexifly.billing.ksef;

import java.security.SecureRandom;

/**
 * Random, checksum-valid Polish NIPs for tests and the KSeF TEST probe — never a real company's number.
 * Weights 6 5 7 2 3 4 5 6 7, check digit = sum mod 11; a check digit of 10 is not issued, so it is skipped.
 */
public final class TestNips {

    private static final int[] WEIGHTS = {6, 5, 7, 2, 3, 4, 5, 6, 7};
    private static final SecureRandom RANDOM = new SecureRandom();

    private TestNips() {
    }

    public static String random() {
        while (true) {
            StringBuilder nip = new StringBuilder(10);
            // the FA(3) / auth XSD pattern [1-9]((\d[1-9])|([1-9]\d))\d{7}: first digit non-zero, digits 2–3 not both 0
            nip.append(1 + RANDOM.nextInt(9));
            nip.append(1 + RANDOM.nextInt(9));
            for (int i = 2; i < 9; i++) {
                nip.append(RANDOM.nextInt(10));
            }
            int check = checkDigit(nip);
            if (check != 10) {
                return nip.append(check).toString();
            }
        }
    }

    public static boolean isValid(String nip) {
        if (nip == null || !nip.matches("\\d{10}")) {
            return false;
        }
        return checkDigit(nip.substring(0, 9)) == nip.charAt(9) - '0';
    }

    private static int checkDigit(CharSequence first9) {
        int sum = 0;
        for (int i = 0; i < 9; i++) {
            sum += WEIGHTS[i] * (first9.charAt(i) - '0');
        }
        return sum % 11;
    }
}
