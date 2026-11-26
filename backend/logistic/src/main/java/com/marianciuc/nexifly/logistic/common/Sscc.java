package com.marianciuc.nexifly.logistic.common;

/** GS1 SSCC (AI 00 + 18 digits) with the mod-10 check digit. */
public final class Sscc {

    /** Demo GS1 company prefix of the platform. */
    private static final String PREFIX = "35901234";

    private Sscc() {
    }

    /** `00` + extension `3` … serial … check digit (20 characters, like the driver app fixtures). */
    public static String of(long serial) {
        String body = PREFIX + String.format("%09d", serial % 1_000_000_000L);
        return "00" + body + checkDigit(body);
    }

    static int checkDigit(String digits17) {
        int sum = 0;
        for (int i = 0; i < digits17.length(); i++) {
            int d = digits17.charAt(digits17.length() - 1 - i) - '0';
            sum += (i % 2 == 0) ? d * 3 : d;
        }
        return (10 - sum % 10) % 10;
    }

    /** Scanner input → canonical 18 digits (drops the `00` AI and separators). */
    public static String normalize(String code) {
        String digits = code == null ? "" : code.replaceAll("\\D", "");
        return digits.length() == 20 && digits.startsWith("00") ? digits.substring(2) : digits;
    }
}
