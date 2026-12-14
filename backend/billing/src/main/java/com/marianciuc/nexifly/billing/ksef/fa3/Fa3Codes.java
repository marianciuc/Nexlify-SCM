package com.marianciuc.nexifly.billing.ksef.fa3;

import java.math.BigDecimal;
import java.util.List;

/**
 * Internal codes → FA(3) codes, as verified in Task 1 ({@code docs/contracts/ksef-test-findings.md}, section FA(3)).
 *
 * <table>
 *   <caption>VAT codes</caption>
 *   <tr><th>internal</th><th>{@code P_12}</th><th>net</th><th>VAT</th></tr>
 *   <tr><td>23</td><td>{@code 23}</td><td>{@code P_13_1}</td><td>{@code P_14_1}</td></tr>
 *   <tr><td>8</td><td>{@code 8}</td><td>{@code P_13_2}</td><td>{@code P_14_2}</td></tr>
 *   <tr><td>5</td><td>{@code 5}</td><td>{@code P_13_3}</td><td>{@code P_14_3}</td></tr>
 *   <tr><td>0 (domestic)</td><td>{@code 0 KR}</td><td>{@code P_13_6_1}</td><td>—</td></tr>
 *   <tr><td>ZW</td><td>{@code zw} (lower case)</td><td>{@code P_13_7}</td><td>—</td></tr>
 *   <tr><td>NP</td><td>{@code np I} (outside Poland)</td><td>{@code P_13_8}</td><td>—</td></tr>
 * </table>
 *
 * Our single NP code is read as "not taxable in Poland" ({@code np I}); the art. 100 ust. 1 pkt 4 variant
 * ({@code np II}, {@code P_13_9}) is not offered by the order model.
 */
public final class Fa3Codes {

    /** Order of the {@code P_13_x}/{@code P_14_x} pairs in the schema. */
    static final List<String> SUMMARY_ORDER = List.of("23", "8", "5", "0", "ZW", "NP");

    private Fa3Codes() {
    }

    public static String p12(String vatCode) {
        return switch (known(vatCode)) {
            case "23", "8", "5" -> vatCode;
            case "0" -> "0 KR";
            case "ZW" -> "zw";
            default -> "np I";
        };
    }

    /** The internal code of a {@code P_12}/{@code P_12Z} value ({@code np I} and {@code np II} → NP). */
    public static String fromP12(String p12) {
        return switch (p12 == null ? "" : p12.trim()) {
            case "23", "8", "5" -> p12.trim();
            case "0 KR" -> "0";
            case "zw" -> "ZW";
            case "np I", "np II" -> "NP";
            default -> throw new IllegalArgumentException("Unsupported P_12 value " + p12);
        };
    }

    public static String p13Field(String vatCode) {
        return switch (known(vatCode)) {
            case "23" -> "P_13_1";
            case "8" -> "P_13_2";
            case "5" -> "P_13_3";
            case "0" -> "P_13_6_1";
            case "ZW" -> "P_13_7";
            default -> "P_13_8";
        };
    }

    /** The VAT field of a code; null for codes without VAT (0, ZW, NP). */
    public static String p14Field(String vatCode) {
        return switch (known(vatCode)) {
            case "23" -> "P_14_1";
            case "8" -> "P_14_2";
            case "5" -> "P_14_3";
            default -> null;
        };
    }

    /** VAT percentage of a code; zero for 0, ZW and NP. */
    static BigDecimal rate(String vatCode) {
        return switch (known(vatCode)) {
            case "23", "8", "5" -> new BigDecimal(vatCode);
            default -> BigDecimal.ZERO;
        };
    }

    /** {@code TFormaPlatnosci}: gotówka 1, karta 2, przelew 6. */
    public static String formaPlatnosci(String method) {
        return switch (method == null ? "" : method) {
            case "PRZELEW" -> "6";
            case "GOTOWKA" -> "1";
            case "KARTA" -> "2";
            default -> throw new IllegalArgumentException("Unknown payment method " + method);
        };
    }

    /** Basis of a VAT exemption: the act ({@code P_19A}), the directive ({@code P_19B}), another basis ({@code P_19C}). */
    public static String p19Field(String kind) {
        return switch (kind == null ? "" : kind) {
            case "USTAWA" -> "P_19A";
            case "DYREKTYWA" -> "P_19B";
            case "INNA" -> "P_19C";
            default -> throw new IllegalArgumentException("Unknown exemption basis kind " + kind);
        };
    }

    private static String known(String vatCode) {
        if (vatCode == null || !SUMMARY_ORDER.contains(vatCode)) {
            throw new IllegalArgumentException("Unknown VAT code " + vatCode);
        }
        return vatCode;
    }
}
