package com.marianciuc.nexifly.inventory.fulfilment;

/**
 * SSCC (GS1 AI 00): extension digit + GS1 company prefix + serial reference = 17 digits, plus the GS1 mod-10 check
 * digit = 18 digits. Human-readable form {@code (00)<18 digits>}.
 */
public final class Sscc {

    /** Demo GS1 company prefix (Poland 590…). */
    public static final String COMPANY_PREFIX = "5901234";

    private Sscc() {
    }

    /** GS1 mod-10 check digit of the data digits (weights 3,1,3,… from the right). */
    public static int checkDigit(String data) {
        if (data == null || !data.matches("\\d+")) {
            throw new IllegalArgumentException("digits expected: " + data);
        }
        int sum = 0;
        for (int i = 0; i < data.length(); i++) {
            int digit = data.charAt(data.length() - 1 - i) - '0';
            sum += i % 2 == 0 ? digit * 3 : digit;
        }
        return (10 - sum % 10) % 10;
    }

    /** 18-digit SSCC for a serial reference. */
    public static String of(int extension, String companyPrefix, long serial) {
        int serialLength = 16 - companyPrefix.length();
        String serialText = String.format("%0" + serialLength + "d", serial);
        if (serialText.length() != serialLength) {
            throw new IllegalArgumentException("serial too long for prefix " + companyPrefix);
        }
        String data = extension + companyPrefix + serialText;
        return data + checkDigit(data);
    }

    public static boolean isValid(String sscc) {
        String digits = normalize(sscc);
        return digits.length() == 18 && checkDigit(digits.substring(0, 17)) == digits.charAt(17) - '0';
    }

    /** Scanner input → 18 digits: strips non-digits and a leading AI {@code 00} of a 20-digit read. */
    public static String normalize(String code) {
        if (code == null) {
            return "";
        }
        String digits = code.replaceAll("\\D", "");
        return digits.length() == 20 && digits.startsWith("00") ? digits.substring(2) : digits;
    }

    public static String humanReadable(String sscc) {
        return "(00)" + sscc;
    }
}
