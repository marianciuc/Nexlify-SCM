package com.marianciuc.nexifly.billing.ksef.fa3;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Everything {@link Fa3Builder} writes into one FA(3) document, already in invoice terms: amounts as the invoice
 * stores them (2 decimals, signed for a correction), VAT codes internal ({@code 23, 8, 5, 0, ZW, NP}; {@link Fa3Codes}
 * maps them). Pure data; no lookups happen while building.
 *
 * @param faKind        {@code VAT, ZAL, ROZ, KOR, KOR_ZAL, KOR_ROZ} ({@code RodzajFaktury})
 * @param saleDate      date of delivery ({@code P_6} when it differs from the issue date), the end of the period when
 *                      {@code saleDateFrom} is set ({@code OkresFa}); for an advance the payment date
 * @param buyer         {@code nip == null} → {@code BrakID = 1}
 * @param lines         {@code FaWiersz} in order (a correction: before/after pairs); ignored for {@code ZAL} and
 *                      {@code KOR_ZAL}
 * @param totals        {@code P_13_x}/{@code P_14_x} per VAT code
 * @param totalGross    {@code P_15}
 * @param exemption     {@code Zwolnienie/P_19}; null → {@code P_19N}
 * @param correction    {@code KOR*} only
 * @param advances      {@code ROZ} only: {@code FakturaZaliczkowa}
 * @param order         {@code ZAL}: {@code Zamowienie}; {@code KOR_ZAL}: the original's order, every row as a before/after
 *                      pair ({@code StanPrzedZ})
 * @param advancePaidAt {@code ZAL} only: {@code Platnosc/Zaplacono + DataZaplaty}
 */
public record Fa3Invoice(String faKind, String number, LocalDate issueDate, LocalDate saleDate, LocalDate saleDateFrom,
                         Party seller, Party buyer, List<Line> lines, List<RateTotal> totals, BigDecimal totalGross,
                         Payment payment, boolean splitPayment, Exemption exemption, Correction correction,
                         List<AdvanceRef> advances, OrderValue order, LocalDate advancePaidAt) {

    public Fa3Invoice {
        lines = lines == null ? List.of() : List.copyOf(lines);
        totals = totals == null ? List.of() : List.copyOf(totals);
        advances = advances == null ? List.of() : List.copyOf(advances);
    }

    /** A party; the address in two lines (street; postal code and city), {@code country} ISO 3166 alpha-2. */
    public record Party(String nip, String name, String addressLine1, String addressLine2, String country) {
    }

    /** {@code before = true}: the state before a correction ({@code StanPrzed = 1}). */
    public record Line(int no, String name, String unit, BigDecimal quantity, BigDecimal unitPriceNet, BigDecimal net,
                       String vatCode, boolean before) {
    }

    public record RateTotal(String vatCode, BigDecimal net, BigDecimal vat) {
    }

    /** {@code method}: PRZELEW, GOTOWKA, KARTA; {@code dueDate} and {@code bankAccount} may be null. */
    public record Payment(String method, LocalDate dueDate, String bankAccount) {
    }

    /** {@code kind}: USTAWA, DYREKTYWA, INNA. */
    public record Exemption(String kind, String text) {
    }

    /**
     * {@code originalKsefNumber == null} → {@code NrKSeFN = 1} (the original is outside KSeF). {@code amountBefore}:
     * {@code P_15ZK} — for KOR_ZAL the payment before the correction, for KOR_ROZ the amount due before it; null for KOR.
     */
    public record Correction(String reason, String originalNumber, LocalDate originalIssueDate,
                             String originalKsefNumber, BigDecimal amountBefore) {
    }

    /** {@code ksefNumber == null} → {@code NrKSeFZN = 1} + {@code NrFaZaliczkowej}. */
    public record AdvanceRef(String number, String ksefNumber) {
    }

    /**
     * A row of {@code Zamowienie}. {@code vat} ({@code P_11VatZ}) as the order holds it; null → computed from the net
     * at the code's rate. {@code before = true}: {@code StanPrzedZ = 1}.
     */
    public record OrderLine(int no, String name, String unit, BigDecimal quantity, BigDecimal unitPriceNet,
                            BigDecimal net, BigDecimal vat, String vatCode, boolean before) {
    }

    /** The order an advance is taken on: its gross value and its lines. */
    public record OrderValue(BigDecimal grossTotal, List<OrderLine> lines) {

        public OrderValue {
            lines = lines == null ? List.of() : List.copyOf(lines);
        }
    }
}
