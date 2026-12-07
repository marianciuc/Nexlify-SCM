package com.marianciuc.nexifly.billing.direct;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.RateTotal;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceLine;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.AdvanceRef;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.Correction;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.Exemption;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.Line;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.OrderLine;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.OrderValue;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.Party;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.Payment;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * A stored direct invoice → {@link Fa3Invoice}. Amounts are the stored ones, never recomputed: per-rate totals from
 * {@code invoice_rate_totals} (computed from the lines only for an invoice issued before V3, which has none), the
 * header's gross as {@code P_15}, line amounts as stored.
 *
 * <table>
 *   <caption>Fields per kind</caption>
 *   <tr><th>kind</th><th>{@code FaWiersz}</th><th>{@code P_13_x}/{@code P_14_x}</th><th>{@code P_15}</th><th>other</th></tr>
 *   <tr><td>VAT</td><td>the lines</td><td>rate totals</td><td>gross</td><td>{@code P_6} or {@code OkresFa}; due date</td></tr>
 *   <tr><td>ZAL</td><td>none</td><td>rate totals (the advance's parts)</td><td>gross (the advance received)</td>
 *       <td>{@code P_6} = payment date; {@code Zaplacono} + {@code DataZaplaty}; {@code Zamowienie} = the order's
 *       gross and priced lines from the inventory snapshot ({@code P_11VatZ} = line gross − net)</td></tr>
 *   <tr><td>ROZ</td><td>the lines: the full delivered value</td>
 *       <td>rate total − Σ stored deductions ({@code invoice_advances}) at that code: what remains due</td>
 *       <td>gross (= the amount due; the header holds it)</td>
 *       <td>{@code FakturaZaliczkowa} per referenced advance ({@code NrKSeFFaZaliczkowej}, or {@code NrKSeFZN} +
 *       {@code NrFaZaliczkowej} outside KSeF) for every counting advance of the order issued before it; no
 *       {@code Rozliczenie} — see below. A negative due amount is a bug: {@code IllegalStateException}</td></tr>
 *   <tr><td>KOR, KOR_ZAL, KOR_ROZ</td><td>per corrected line a pair: the state before ({@code StanPrzed = 1},
 *       from {@code before_*}) then after</td><td>rate totals (signed deltas over all lines of the original)</td>
 *       <td>gross (signed)</td><td>{@code PrzyczynaKorekty}, {@code TypKorekty = 2}, {@code DaneFaKorygowanej} of
 *       the original ({@code NrKSeFN} when it has no KSeF number); KOR_ZAL and KOR_ROZ also {@code P_15ZK} = the
 *       original's gross after its earlier non-cancelled corrections. KOR_ZAL: no {@code FaWiersz}, but the
 *       advance's declared {@code Zamowienie} as unchanged before/after pairs. No {@code Platnosc} when the gross
 *       is negative</td></tr>
 * </table>
 *
 * <p>ROZ: the XSD documents {@code P_15} of an art. 106f ust. 3 invoice as "kwota pozostała do zapłaty", and
 * {@code FaWiersz} as "pełne wartości zamówienia lub umowy"; {@code P_13_x}/{@code P_14_x} therefore carry the due
 * part per rate (their sum is {@code P_15}). {@code Rozliczenie/Odliczenia} is documented as "kwota odliczona od
 * kwoty wykazanej w polu P_15", i.e. a further deduction from what is already due, so the advances are not repeated
 * there.
 *
 * <p>Parties: address line 1 = street, line 2 = postal code and city; a seller without a structured address (profile
 * from before V3) uses its one-line address. A NIP is reduced to its digits (spaces, dashes and a {@code PL} prefix
 * dropped); a buyer without one → {@code BrakID}. The seller's country may be the default {@code PL}.
 */
@Component
@RequiredArgsConstructor
public class Fa3Mapper {

    private final InvoiceRateTotals rateTotals;
    private final InvoiceRepository invoices;
    private final AdvanceLedgers ledgers;

    /**
     * @param deductions a ROZ's rows of {@code invoice_advances} (ignored for other kinds)
     * @param order      {@code Zamowienie}: for a ZAL the order of the snapshot ({@link #order(InvoiceSource)}), for
     *                   a KOR_ZAL the order its advance declared (read back from the advance's stored document);
     *                   null → no order block; ignored for other kinds
     */
    public Fa3Invoice map(Invoice inv, List<InvoiceAdvance> deductions, OrderValue order) {
        String kind = faKind(inv);
        boolean correction = inv.getKind() == InvoiceKind.DIRECT_CORRECTION;
        List<InvoiceAdvance> rows = deductions == null ? List.of() : deductions;
        List<Fa3Invoice.RateTotal> totals = totals(inv, kind, correction, rows);
        return new Fa3Invoice(kind, inv.getNumber(), date(inv.getIssuedAt()), inv.getSaleDate(), inv.getSaleDateFrom(),
                seller(inv), buyer(inv), correction ? pairs(inv) : lines(inv), totals, Amounts.scale(inv.getGross()),
                new Payment(inv.getPaymentMethod() == null ? InvoiceSettings.DEFAULT_PAYMENT_METHOD : inv.getPaymentMethod(),
                        inv.getDueAt() == null ? null : date(inv.getDueAt()), blankToNull(inv.getIssuerIban())),
                inv.isSplitPayment(), exemption(inv), correction ? correctionOf(inv, kind) : null,
                "ROZ".equals(kind) ? advanceRefs(inv) : List.of(),
                "ZAL".equals(kind) ? order : "KOR_ZAL".equals(kind) ? beforeAndAfter(order) : null,
                "ZAL".equals(kind) ? inv.getAdvancePaidAt() : null);
    }

    /** The stored {@code fa_kind}; derived from the kind for an invoice without one. PROFORMA has none. */
    static String faKind(Invoice inv) {
        if (inv.getFaKind() != null) {
            return inv.getFaKind();
        }
        return switch (inv.getKind()) {
            case ADVANCE -> "ZAL";
            case DIRECT -> "VAT";
            case DIRECT_CORRECTION -> "KOR";
            default -> throw new IllegalArgumentException(inv.getKind() + " has no FA(3) form");
        };
    }

    // ------------------------------------------------------------------------------------------ amounts

    private List<Fa3Invoice.RateTotal> totals(Invoice inv, String kind, boolean correction, List<InvoiceAdvance> rows) {
        List<RateTotal> stored = rateTotals.find(inv.getId());
        Map<String, BigDecimal[]> byCode = new LinkedHashMap<>();
        if (!stored.isEmpty()) {
            stored.forEach(t -> add(byCode, t.vatCode(), t.net(), t.vat()));
        } else if (correction) {
            for (InvoiceLine r : inv.getLines()) {
                add(byCode, r.getVatCode(), r.getNet(), r.getVat());
                if (r.getBeforeVatCode() != null && r.getBeforeNet() != null) {
                    add(byCode, r.getBeforeVatCode(), r.getBeforeNet().negate(),
                            DirectInvoiceMath.vatOf(r.getBeforeNet(), r.getBeforeVatCode()).negate());
                }
            }
        } else if ("ZAL".equals(kind)) {
            inv.getLines().forEach(l -> add(byCode, l.getVatCode(), l.getNet(), l.getVat()));
        } else {
            Map<String, BigDecimal> net = new LinkedHashMap<>();
            inv.getLines().forEach(l -> net.merge(l.getVatCode(), l.getNet(), BigDecimal::add));
            DirectInvoiceMath.totalsByCode(net).forEach(t -> add(byCode, t.vatCode(), t.net(), t.vat()));
        }
        if ("ROZ".equals(kind)) {
            rows.forEach(d -> add(byCode, d.getVatCode(), d.getNet().negate(), d.getVat().negate()));
            byCode.forEach((code, sum) -> {
                if (sum[0].signum() < 0 || sum[1].signum() < 0) {
                    // AdvanceMath.settle never leaves a negative due amount; this would be a bug in the stored rows
                    throw new IllegalStateException("Settlement invoice " + inv.getNumber() + " would show a negative "
                            + "amount due at " + code + " %: net " + sum[0].toPlainString() + ", VAT "
                            + sum[1].toPlainString());
                }
            });
        }
        List<Fa3Invoice.RateTotal> out = new ArrayList<>();
        byCode.entrySet().stream()
                .sorted(Comparator.comparingInt(e -> DirectInvoiceMath.displayOrder(e.getKey())))
                .forEach(e -> out.add(new Fa3Invoice.RateTotal(e.getKey(), Amounts.scale(e.getValue()[0]),
                        Amounts.scale(e.getValue()[1]))));
        return out;
    }

    private static void add(Map<String, BigDecimal[]> byCode, String code, BigDecimal net, BigDecimal vat) {
        BigDecimal[] sum = byCode.computeIfAbsent(code, c -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
        sum[0] = sum[0].add(net == null ? BigDecimal.ZERO : net);
        sum[1] = sum[1].add(vat == null ? BigDecimal.ZERO : vat);
    }

    // ------------------------------------------------------------------------------------------ lines

    private static List<Line> lines(Invoice inv) {
        List<Line> out = new ArrayList<>();
        for (InvoiceLine l : inv.getLines()) {
            out.add(new Line(out.size() + 1, l.getName(), l.getUnit(), l.getQuantity(), l.getUnitPriceNet(), l.getNet(),
                    l.getVatCode(), false));
        }
        return out;
    }

    /** A correction's rows as before/after pairs, numbered 1, 2, 3, … in row order. */
    private static List<Line> pairs(Invoice inv) {
        List<Line> out = new ArrayList<>();
        for (InvoiceLine r : inv.getLines()) {
            out.add(new Line(out.size() + 1, r.getName(), r.getUnit(), r.getBeforeQuantity(), r.getBeforeUnitPriceNet(),
                    r.getBeforeNet(), r.getBeforeVatCode(), true));
            out.add(new Line(out.size() + 1, r.getName(), r.getUnit(), r.getQuantity(), r.getUnitPriceNet(), r.getNet(),
                    r.getVatCode(), false));
        }
        return out;
    }

    /**
     * The order's gross and its priced lines, as the snapshot has them; a line's VAT is its gross − net when the
     * snapshot has the line gross (so the rows add up to the order's gross), else left to the builder.
     */
    static OrderValue order(InvoiceSource src) {
        List<OrderLine> lines = new ArrayList<>();
        for (InvoiceSource.Line l : src.lines()) {
            if (l.lineNet() == null) {
                continue;
            }
            String name = l.name() != null ? l.name() : (l.sku() != null ? l.sku() : "—");
            BigDecimal net = Amounts.scale(l.lineNet());
            BigDecimal vat = l.lineGross() == null ? null : Amounts.scale(l.lineGross()).subtract(net);
            lines.add(new OrderLine(lines.size() + 1, name, l.unit(), BigDecimal.valueOf(l.quantity()), l.unitNetPrice(),
                    net, vat, l.vatRate(), false));
        }
        return new OrderValue(AdvanceLedgers.orderGross(src), lines);
    }

    /**
     * A KOR_ZAL does not change the order: every row the advance declared, written before ({@code StanPrzedZ}) and
     * after the correction alike, numbered 1, 2, 3, … ("w celu potwierdzenia braku zmiany wartości danej pozycji").
     */
    static OrderValue beforeAndAfter(OrderValue declared) {
        if (declared == null) {
            return null;
        }
        List<OrderLine> rows = new ArrayList<>();
        for (OrderLine l : declared.lines()) {
            rows.add(new OrderLine(rows.size() + 1, l.name(), l.unit(), l.quantity(), l.unitPriceNet(), l.net(), l.vat(),
                    l.vatCode(), true));
            rows.add(new OrderLine(rows.size() + 1, l.name(), l.unit(), l.quantity(), l.unitPriceNet(), l.net(), l.vat(),
                    l.vatCode(), false));
        }
        return new OrderValue(declared.grossTotal(), rows);
    }

    // ------------------------------------------------------------------------------------------ references

    /**
     * {@code DaneFaKorygowanej} of the original, and for KOR_ZAL/KOR_ROZ {@code P_15ZK}: the original's gross (the
     * advance paid, or the amount due of a ROZ) after its non-cancelled corrections issued before this one.
     */
    private Correction correctionOf(Invoice inv, String kind) {
        Invoice original = invoices.findById(inv.getCorrectsInvoiceId()).orElseThrow(
                () -> new IllegalStateException("Correction " + inv.getNumber() + " without its original"));
        BigDecimal before = null;
        if ("KOR_ZAL".equals(kind) || "KOR_ROZ".equals(kind)) {
            before = original.getGross();
            for (Invoice c : invoices.findByCorrectsInvoiceIdIn(List.of(original.getId()))) {
                if (!c.getId().equals(inv.getId()) && CorrectionStates.live(c)
                        && CorrectionStates.ISSUE_ORDER.compare(c, inv) < 0) {
                    before = before.add(c.getGross());
                }
            }
            before = Amounts.scale(before);
        }
        return new Correction(inv.getReason(), original.getNumber(), date(original.getIssuedAt()),
                blankToNull(original.getKsefNumber()), before);
    }

    /**
     * Art. 106f ust. 3: the numbers of the advance invoices issued before the settlement invoice — every counting
     * advance of the order (ADVANCE, not cancelled, not REJECTED; {@link AdvanceLedgers}) issued no later than this
     * ROZ, whatever this ROZ itself deducted and whatever is left of it, oldest first.
     */
    private List<AdvanceRef> advanceRefs(Invoice inv) {
        if (inv.getSalesOrderId() == null) {
            return List.of();
        }
        List<Invoice> refs = ledgers.ledger(inv.getIssuerCompanyId(), inv.getSalesOrderId()).advances().stream()
                .filter(a -> !a.getIssuedAt().isAfter(inv.getIssuedAt()))
                .toList();
        return refs.stream()
                .sorted(Comparator.comparing(Invoice::getIssuedAt).thenComparing(Invoice::getNumber))
                .map(a -> new AdvanceRef(a.getNumber(), blankToNull(a.getKsefNumber())))
                .toList();
    }

    // ------------------------------------------------------------------------------------------ parties

    static Party seller(Invoice inv) {
        boolean structured = inv.getIssuerStreet() != null && !inv.getIssuerStreet().isBlank();
        return new Party(nip(inv.getIssuerNip()), inv.getIssuerName(),
                structured ? inv.getIssuerStreet() : inv.getIssuerAddress(),
                structured ? town(inv.getIssuerPostalCode(), inv.getIssuerCity()) : null, country(inv.getIssuerCountry()));
    }

    static Party buyer(Invoice inv) {
        String town = town(inv.getBuyerPostalCode(), inv.getBuyerCity());
        boolean structured = (inv.getBuyerStreet() != null && !inv.getBuyerStreet().isBlank()) || town != null;
        return new Party(nip(inv.getBuyerNip()), inv.getBuyerName(),
                structured ? inv.getBuyerStreet() : inv.getBuyerAddress(), structured ? town : null,
                country(inv.getBuyerCountry()));
    }

    /** ISO 3166-1 alpha-2 in upper case (inventory accepts {@code de}); blank → null. */
    static String country(String raw) {
        return raw == null || raw.isBlank() ? null : raw.trim().toUpperCase(Locale.ROOT);
    }

    /** Digits of a Polish NIP: spaces and dashes dropped, a leading {@code PL} removed; blank → null. */
    static String nip(String raw) {
        if (raw == null) {
            return null;
        }
        String n = raw.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
        if (n.startsWith("PL")) {
            n = n.substring(2);
        }
        return n.isEmpty() ? null : n;
    }

    private static String town(String postalCode, String city) {
        String t = String.join(" ", java.util.stream.Stream.of(postalCode, city)
                .filter(s -> s != null && !s.isBlank()).map(String::trim).toList());
        return t.isEmpty() ? null : t;
    }

    private static Exemption exemption(Invoice inv) {
        return inv.getExemptionBasisKind() == null || inv.getExemptionBasisText() == null ? null
                : new Exemption(inv.getExemptionBasisKind(), inv.getExemptionBasisText());
    }

    private static LocalDate date(Instant at) {
        return LocalDate.ofInstant(at, NexlifyTime.ZONE);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
