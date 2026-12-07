package com.marianciuc.nexifly.billing.ksef.fa3;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;

import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.AdvanceRef;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.Line;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.Party;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.RateTotal;

/**
 * Writes an {@link Fa3Invoice} as an FA(3) document (namespace {@value #NS}, form {@code FA (3)} version
 * {@code 1-0E}) with StAX in UTF-8, element order as in the XSD. The caller validates the result with
 * {@link Fa3Schema}; the builder itself never decides about amounts.
 *
 * <p>Text goes through the StAX writer's escaping only ({@code &}, {@code <}, {@code >}); characters that XML 1.0
 * does not allow (C0 controls other than tab, line feed and carriage return, U+FFFE/U+FFFF, unpaired surrogates)
 * are <b>stripped</b> rather than rejected: names come from customer master data and a stray control character must
 * not block an invoice. A text that is empty after stripping is left out where the schema allows it.
 *
 * <p>A KOR_ZAL writes no {@code FaWiersz} (its advance never had any) but the order as before/after pairs; a
 * correction with a negative gross writes no {@code Platnosc} (it is money going back to the buyer).
 *
 * <p>Fixed annotations: {@code P_16}, {@code P_17}, {@code P_18}, {@code P_23} = 2, no new means of transport, no
 * margin scheme; {@code P_18A} = 1 with split payment; {@code JST}/{@code GV} = 2; {@code TypKorekty} = 2.
 */
public class Fa3Builder {

    public static final String NS = "http://crd.gov.pl/wzor/2025/06/25/13775/";

    private static final XMLOutputFactory OUTPUT = XMLOutputFactory.newFactory();

    private final Clock clock;

    public Fa3Builder(Clock clock) {
        this.clock = clock;
    }

    public byte[] build(Fa3Invoice inv) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
        try {
            XMLStreamWriter w = OUTPUT.createXMLStreamWriter(out, "UTF-8");
            new Writer(w).document(inv);
            w.flush();
            w.close();
        } catch (XMLStreamException e) {
            throw new IllegalStateException("Cannot write FA(3) document " + inv.number(), e);
        }
        return out.toByteArray();
    }

    /** One document. */
    private final class Writer {

        private final XMLStreamWriter w;

        Writer(XMLStreamWriter w) {
            this.w = w;
        }

        void document(Fa3Invoice inv) throws XMLStreamException {
            w.writeStartDocument("UTF-8", "1.0");
            w.setDefaultNamespace(NS);
            w.writeStartElement(NS, "Faktura");
            w.writeDefaultNamespace(NS);
            header();
            seller(inv.seller());
            buyer(inv.buyer());
            fa(inv);
            w.writeEndElement();
            w.writeEndDocument();
        }

        private void header() throws XMLStreamException {
            start("Naglowek");
            start("KodFormularza");
            w.writeAttribute("kodSystemowy", "FA (3)");
            w.writeAttribute("wersjaSchemy", "1-0E");
            w.writeCharacters("FA");
            end();
            element("WariantFormularza", "3");
            element("DataWytworzeniaFa",
                    DateTimeFormatter.ISO_INSTANT.format(clock.instant().truncatedTo(ChronoUnit.SECONDS)));
            end();
        }

        private void seller(Party p) throws XMLStreamException {
            start("Podmiot1");
            start("DaneIdentyfikacyjne");
            element("NIP", p.nip());
            element("Nazwa", p.name());
            end();
            address(p, true);
            end();
        }

        private void buyer(Party p) throws XMLStreamException {
            start("Podmiot2");
            start("DaneIdentyfikacyjne");
            if (blank(p.nip())) {
                element("BrakID", "1");
            } else {
                element("NIP", p.nip());
            }
            optional("Nazwa", p.name());
            end();
            address(p, false);
            element("JST", "2");
            element("GV", "2");
            end();
        }

        /** {@code Adres}: required for the seller (an empty line then fails validation), left out for a buyer without one. */
        private void address(Party p, boolean required) throws XMLStreamException {
            String line1 = blank(p.addressLine1()) ? p.addressLine2() : p.addressLine1();
            String line2 = blank(p.addressLine1()) ? null : p.addressLine2();
            if (blank(line1) && !required) {
                return;
            }
            start("Adres");
            element("KodKraju", blank(p.country()) ? "PL" : p.country().trim());
            element("AdresL1", line1);
            optional("AdresL2", line2);
            end();
        }

        private void fa(Fa3Invoice inv) throws XMLStreamException {
            boolean zal = "ZAL".equals(inv.faKind());
            start("Fa");
            element("KodWaluty", "PLN");
            element("P_1", date(inv.issueDate()));
            element("P_2", inv.number());
            saleDate(inv);
            totals(inv.totals());
            element("P_15", amount(inv.totalGross()));
            annotations(inv);
            element("RodzajFaktury", inv.faKind());
            if (inv.correction() != null) {
                correction(inv.correction());
            }
            for (AdvanceRef a : inv.advances()) {
                start("FakturaZaliczkowa");
                if (blank(a.ksefNumber())) {
                    element("NrKSeFZN", "1");
                    element("NrFaZaliczkowej", a.number());
                } else {
                    element("NrKSeFFaZaliczkowej", a.ksefNumber());
                }
                end();
            }
            boolean orderOnly = zal || "KOR_ZAL".equals(inv.faKind());
            if (!orderOnly) {
                for (Line l : inv.lines()) {
                    line(l);
                }
            }
            if (!refund(inv)) {
                payment(inv, zal);
            }
            if (orderOnly && inv.order() != null) {
                order(inv.order());
            }
            end();
        }

        /** A correction that lowers the amount: money goes back to the buyer, so no seller payment terms are written. */
        private boolean refund(Fa3Invoice inv) {
            return inv.correction() != null && inv.totalGross() != null && inv.totalGross().signum() < 0;
        }

        /** {@code OkresFa} for a period, else {@code P_6} when the sale date differs from the issue date. */
        private void saleDate(Fa3Invoice inv) throws XMLStreamException {
            if (inv.saleDateFrom() != null && inv.saleDate() != null) {
                start("OkresFa");
                element("P_6_Od", date(inv.saleDateFrom()));
                element("P_6_Do", date(inv.saleDate()));
                end();
            } else if (inv.saleDate() != null && !inv.saleDate().equals(inv.issueDate())) {
                element("P_6", date(inv.saleDate()));
            }
        }

        private void totals(List<RateTotal> totals) throws XMLStreamException {
            List<RateTotal> ordered = totals.stream()
                    .sorted(Comparator.comparingInt(t -> Fa3Codes.SUMMARY_ORDER.indexOf(t.vatCode())))
                    .toList();
            for (RateTotal t : ordered) {
                element(Fa3Codes.p13Field(t.vatCode()), amount(t.net()));
                String vatField = Fa3Codes.p14Field(t.vatCode());
                if (vatField != null) {
                    element(vatField, amount(t.vat()));
                }
            }
        }

        private void annotations(Fa3Invoice inv) throws XMLStreamException {
            start("Adnotacje");
            element("P_16", "2");
            element("P_17", "2");
            element("P_18", "2");
            element("P_18A", inv.splitPayment() ? "1" : "2");
            start("Zwolnienie");
            if (inv.exemption() == null) {
                element("P_19N", "1");
            } else {
                element("P_19", "1");
                element(Fa3Codes.p19Field(inv.exemption().kind()), inv.exemption().text());
            }
            end();
            start("NoweSrodkiTransportu");
            element("P_22N", "1");
            end();
            element("P_23", "2");
            start("PMarzy");
            element("P_PMarzyN", "1");
            end();
            end();
        }

        private void correction(Fa3Invoice.Correction c) throws XMLStreamException {
            optional("PrzyczynaKorekty", c.reason());
            element("TypKorekty", "2");
            start("DaneFaKorygowanej");
            element("DataWystFaKorygowanej", date(c.originalIssueDate()));
            element("NrFaKorygowanej", c.originalNumber());
            if (blank(c.originalKsefNumber())) {
                element("NrKSeFN", "1");
            } else {
                element("NrKSeF", "1");
                element("NrKSeFFaKorygowanej", c.originalKsefNumber());
            }
            end();
            if (c.amountBefore() != null) {
                element("P_15ZK", amount(c.amountBefore()));
            }
        }

        private void line(Line l) throws XMLStreamException {
            start("FaWiersz");
            element("NrWierszaFa", Integer.toString(l.no()));
            element("P_7", l.name());
            optional("P_8A", l.unit());
            element("P_8B", quantity(l.quantity()));
            optional("P_9A", price(l.unitPriceNet()));
            element("P_11", amount(l.net()));
            element("P_12", Fa3Codes.p12(l.vatCode()));
            if (l.before()) {
                element("StanPrzed", "1");
            }
            end();
        }

        /** Advance: paid ({@code Zaplacono} + date); otherwise the due date when there is one. Then form and account. */
        private void payment(Fa3Invoice inv, boolean zal) throws XMLStreamException {
            Fa3Invoice.Payment p = inv.payment();
            if (p == null) {
                return;
            }
            start("Platnosc");
            if (zal && inv.advancePaidAt() != null) {
                element("Zaplacono", "1");
                element("DataZaplaty", date(inv.advancePaidAt()));
            } else if (p.dueDate() != null) {
                start("TerminPlatnosci");
                element("Termin", date(p.dueDate()));
                end();
            }
            element("FormaPlatnosci", Fa3Codes.formaPlatnosci(p.method()));
            String account = p.bankAccount() == null ? "" : clean(p.bankAccount()).replaceAll("\\s+", "");
            if ("PRZELEW".equals(p.method()) && !account.isEmpty()) {
                start("RachunekBankowy");
                element("NrRB", account);
                end();
            }
            end();
        }

        /**
         * {@code Zamowienie}: the order's gross and its lines; {@code P_11VatZ} as the order holds it, computed at the
         * line's rate (HALF_UP) only when it does not; {@code StanPrzedZ} on the rows before a correction.
         */
        private void order(Fa3Invoice.OrderValue o) throws XMLStreamException {
            start("Zamowienie");
            element("WartoscZamowienia", amount(o.grossTotal()));
            for (Fa3Invoice.OrderLine l : o.lines()) {
                start("ZamowienieWiersz");
                element("NrWierszaZam", Integer.toString(l.no()));
                element("P_7Z", l.name());
                optional("P_8AZ", l.unit());
                element("P_8BZ", quantity(l.quantity()));
                optional("P_9AZ", price(l.unitPriceNet()));
                element("P_11NettoZ", amount(l.net()));
                element("P_11VatZ", amount(l.vat() != null ? l.vat() : l.net().multiply(Fa3Codes.rate(l.vatCode()))
                        .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP)));
                element("P_12Z", Fa3Codes.p12(l.vatCode()));
                if (l.before()) {
                    element("StanPrzedZ", "1");
                }
                end();
            }
            end();
        }

        // -------------------------------------------------------------------------------------- primitives

        private void start(String name) throws XMLStreamException {
            w.writeStartElement(NS, name);
        }

        private void end() throws XMLStreamException {
            w.writeEndElement();
        }

        /** A required element: written even when empty (the validator then names it). */
        private void element(String name, String value) throws XMLStreamException {
            start(name);
            w.writeCharacters(value == null ? "" : clean(value));
            end();
        }

        private void optional(String name, String value) throws XMLStreamException {
            if (!blank(value)) {
                element(name, value);
            }
        }
    }

    /** Removes the characters XML 1.0 does not allow; everything else is kept as it is. */
    static String clean(String s) {
        StringBuilder b = new StringBuilder(s.length());
        int i = 0;
        while (i < s.length()) {
            int cp = s.codePointAt(i);
            if (cp == 0x9 || cp == 0xA || cp == 0xD || (cp >= 0x20 && cp <= 0xD7FF) || (cp >= 0xE000 && cp <= 0xFFFD)
                    || cp >= 0x10000) {
                b.appendCodePoint(cp);
            }
            i += Character.charCount(cp);
        }
        return b.toString();
    }

    private static boolean blank(String s) {
        return s == null || clean(s).isBlank();
    }

    private static String date(LocalDate d) {
        return d == null ? "" : d.toString();
    }

    /** {@code TKwotowy}: two decimals. */
    static String amount(BigDecimal v) {
        return v == null ? "" : v.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    /** {@code TIlosci}: as stored, without trailing zeros ({@code 10}, {@code 2.5}). */
    static String quantity(BigDecimal v) {
        return v == null ? "" : v.stripTrailingZeros().toPlainString();
    }

    /** {@code TKwotowy2}: at least two decimals, the stored ones (up to 4) kept ({@code 100.00}, {@code 3.3333}). */
    static String price(BigDecimal v) {
        if (v == null) {
            return null;
        }
        BigDecimal s = v.stripTrailingZeros();
        return (s.scale() < 2 ? s.setScale(2, RoundingMode.UNNECESSARY) : s).toPlainString();
    }
}
