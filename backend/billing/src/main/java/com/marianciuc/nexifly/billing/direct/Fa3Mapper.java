package com.marianciuc.nexifly.billing.direct;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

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
 *       gross and priced lines from the inventory snapshot</td></tr>
 *   <tr><td>ROZ</td><td>the lines: the full delivered value</td>
 *       <td>rate total − Σ stored deductions ({@code invoice_advances}) at that code: what remains due</td>
 *       <td>gross (= the amount due; the header holds it)</td>
 *       <td>{@code FakturaZaliczkowa} per referenced advance ({@code NrKSeFFaZaliczkowej}, or {@code NrKSeFZN} +
 *       {@code NrFaZaliczkowej} outside KSeF); no {@code Rozliczenie} — see below</td></tr>
 *   <tr><td>KOR, KOR_ZAL, KOR_ROZ</td><td>per corrected line a pair: the state before ({@code StanPrzed = 1},
 *       from {@code before_*}) then after</td><td>rate totals (signed deltas over all lines of the original)</td>
 *       <td>gross (signed)</td><td>{@code PrzyczynaKorekty}, {@code TypKorekty = 2}, {@code DaneFaKorygowanej} of
 *       the original ({@code NrKSeFN} when it has no KSeF number)</td></tr>
 * </table>
 *
 * <p>ROZ: the XSD documents {@code P_15} of an art. 106f ust. 3 invoice as "kwota pozostała do zapłaty", and
 * {@code FaWiersz} as "pełne wartości zamówienia lub umowy"; {@code P_13_x}/{@code P_14_x} therefore carry the due
 * part per rate (their sum is {@code P_15}). {@code Rozliczenie/Odliczenia} is documented as "kwota odliczona od
 * kwoty wykazanej w polu P_15", i.e. a further deduction from what is already due, so the advances are not repeated
 * there. The advances referenced are those this ROZ deducted from; when it deducted nothing (its open advance was at
 * codes it does not have), the order's counting advances issued before it that still have a value.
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
     * @param deductions   a ROZ's rows of {@code invoice_advances} (ignored for other kinds)
     * @param sourceOrNull the order snapshot; an advance needs it for {@code Zamowienie} (null → no order block)
     */
    public Fa3Invoice map(Invoice inv, List<InvoiceAdvance> deductions, InvoiceSource sourceOrNull) {
        String kind = faKind(inv);
        boolean correction = inv.getKind() == InvoiceKind.DIRECT_CORRECTION;
        List<InvoiceAdvance> rows = deductions == null ? List.of() : deductions;
        List<Fa3Invoice.RateTotal> totals = totals(inv, kind, correction, rows);
        return new Fa3Invoice(kind, inv.getNumber(), date(inv.getIssuedAt()), inv.getSaleDate(), inv.getSaleDateFrom(),
                seller(inv), buyer(inv), correction ? pairs(inv) : lines(inv), totals, Amounts.scale(inv.getGross()),
                new Payment(inv.getPaymentMethod() == null ? InvoiceSettings.DEFAULT_PAYMENT_METHOD : inv.getPaymentMethod(),
                        inv.getDueAt() == null ? null : date(inv.getDueAt()), blankToNull(inv.getIssuerIban())),
                inv.isSplitPayment(), exemption(inv), correction ? correctionOf(inv) : null,
                "ROZ".equals(kind) ? advanceRefs(inv, rows) : List.of(),
                "ZAL".equals(kind) && sourceOrNull != null ? order(sourceOrNull) : null,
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

    /** The order's gross and its priced lines, as the snapshot has them. */
    static OrderValue order(InvoiceSource src) {
        List<Line> lines = new ArrayList<>();
        for (InvoiceSource.Line l : src.lines()) {
            if (l.lineNet() == null) {
                continue;
            }
            String name = l.name() != null ? l.name() : (l.sku() != null ? l.sku() : "—");
            lines.add(new Line(lines.size() + 1, name, l.unit(), BigDecimal.valueOf(l.quantity()), l.unitNetPrice(),
                    Amounts.scale(l.lineNet()), l.vatRate(), false));
        }
        return new OrderValue(AdvanceLedgers.orderGross(src), lines);
    }

    // ------------------------------------------------------------------------------------------ references

    private Correction correctionOf(Invoice inv) {
        Invoice original = invoices.findById(inv.getCorrectsInvoiceId()).orElseThrow(
                () -> new IllegalStateException("Correction " + inv.getNumber() + " without its original"));
        return new Correction(inv.getReason(), original.getNumber(), date(original.getIssuedAt()),
                blankToNull(original.getKsefNumber()));
    }

    /**
     * The advances a ROZ deducted from (oldest first); when it deducted nothing, the order's counting advances
     * (ADVANCE, not cancelled, not REJECTED) issued before it whose amount after their corrections is above zero.
     */
    private List<AdvanceRef> advanceRefs(Invoice inv, List<InvoiceAdvance> rows) {
        Set<UUID> deducted = new LinkedHashSet<>();
        rows.forEach(d -> deducted.add(d.getAdvanceInvoiceId()));
        List<Invoice> refs;
        if (!deducted.isEmpty()) {
            refs = invoices.findAllById(deducted);
        } else if (inv.getSalesOrderId() != null) {
            AdvanceLedgers.AdvanceLedger ledger = ledgers.ledger(inv.getIssuerCompanyId(), inv.getSalesOrderId());
            refs = ledger.advances().stream()
                    .filter(a -> !a.getIssuedAt().isAfter(inv.getIssuedAt()))
                    .filter(a -> ledger.grossByAdvance().getOrDefault(a.getId(), Map.of()).values().stream()
                            .reduce(BigDecimal.ZERO, BigDecimal::add).signum() > 0)
                    .toList();
        } else {
            refs = List.of();
        }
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
                structured ? town(inv.getIssuerPostalCode(), inv.getIssuerCity()) : null, inv.getIssuerCountry());
    }

    static Party buyer(Invoice inv) {
        String town = town(inv.getBuyerPostalCode(), inv.getBuyerCity());
        boolean structured = (inv.getBuyerStreet() != null && !inv.getBuyerStreet().isBlank()) || town != null;
        return new Party(nip(inv.getBuyerNip()), inv.getBuyerName(),
                structured ? inv.getBuyerStreet() : inv.getBuyerAddress(), structured ? town : null,
                inv.getBuyerCountry());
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
