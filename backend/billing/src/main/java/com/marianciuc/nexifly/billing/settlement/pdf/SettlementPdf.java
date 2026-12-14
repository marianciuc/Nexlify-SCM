package com.marianciuc.nexifly.billing.settlement.pdf;

import java.awt.Color;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.stream.Stream;

import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfPCell;
import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.commons.time.NexlifyTime;

/**
 * What the three settlement PDFs share: Helvetica with Cp1250 (Polish letters without embedding fonts, as
 * {@code DirectInvoicePdfRenderer}), text cleaned to what that font can draw, {@code 1 230,00 zł} amounts, the file
 * names and small cell builders. One instance per rendering (a {@link Font} is cheap, the base fonts are cached).
 */
public final class SettlementPdf {

    static final Color GRID = new Color(0xD0, 0xD4, 0xDA);
    static final Color HEAD = new Color(0xF2, 0xF4, 0xF7);
    static final Color ALERT = new Color(0xB0, 0x1E, 0x1E);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final int SHORT_NAME_MAX = 30;

    final Font regular;
    final Font bold;
    final Font small;
    final Font title;
    final Font alert;
    final BaseFont boldBase;

    SettlementPdf() {
        try {
            BaseFont base = BaseFont.createFont(BaseFont.HELVETICA, BaseFont.CP1250, BaseFont.NOT_EMBEDDED);
            boldBase = BaseFont.createFont(BaseFont.HELVETICA_BOLD, BaseFont.CP1250, BaseFont.NOT_EMBEDDED);
            regular = new Font(base, 9);
            small = new Font(base, 7.5f);
            bold = new Font(boldBase, 9);
            title = new Font(boldBase, 15);
            alert = new Font(boldBase, 10, Font.NORMAL, ALERT);
        } catch (Exception e) {
            throw new IllegalStateException("PDF fonts unavailable", e);
        }
    }

    // ------------------------------------------------------------------------------------------ text

    /**
     * Text as Helvetica Cp1250 can draw it: composed to NFC first (a decomposed "o" + U+0301 is one "ó"), then every
     * character outside Cp1250 becomes one "?", so nothing user-supplied vanishes silently (the font would drop it).
     */
    static String clean(String text) {
        if (text == null) {
            return "";
        }
        CharsetEncoder encoder = Charset.forName("windows-1250").newEncoder();
        String composed = Normalizer.normalize(text, Normalizer.Form.NFC);
        StringBuilder out = new StringBuilder(composed.length());
        composed.codePoints().forEach(cp -> {
            String ch = new String(Character.toChars(cp));
            // a control character other than a space is never meant to be drawn
            boolean control = Character.isISOControl(cp);
            out.append(!control && encoder.canEncode(ch) ? ch : (control ? " " : "?"));
        });
        return out.toString();
    }

    /** {@code 1230 → "1 230,00"}: two decimals (half up), a space between thousands, a comma. */
    public static String money(BigDecimal amount) {
        BigDecimal v = (amount == null ? BigDecimal.ZERO : amount).setScale(2, RoundingMode.HALF_UP);
        String plain = v.abs().toPlainString();
        int dot = plain.indexOf('.');
        String whole = plain.substring(0, dot);
        StringBuilder grouped = new StringBuilder();
        for (int i = 0; i < whole.length(); i++) {
            if (i > 0 && (whole.length() - i) % 3 == 0) {
                grouped.append(' ');
            }
            grouped.append(whole.charAt(i));
        }
        return (v.signum() < 0 ? "-" : "") + grouped + "," + plain.substring(dot + 1);
    }

    /** {@code "1 230,00 zł"}. */
    public static String zl(BigDecimal amount) {
        return money(amount) + " zł";
    }

    /** The moment as {@code yyyy-MM-dd HH:mm} Warsaw time. */
    static String moment(Instant at) {
        return at == null ? "" : DATE_TIME.format(at.atZone(NexlifyTime.ZONE));
    }

    /** The day of a stored ISO moment ({@code 2026-12-04T08:00:00Z}) in Warsaw, or the text itself when it is a day. */
    static String dayOf(String isoMoment) {
        if (isoMoment == null || isoMoment.isBlank()) {
            return "";
        }
        if (isoMoment.length() == 10) {
            return isoMoment;
        }
        return Instant.parse(isoMoment).atZone(NexlifyTime.ZONE).toLocalDate().toString();
    }

    static String day(LocalDate d) {
        return d == null ? "" : d.toString();
    }

    // ------------------------------------------------------------------------------------------ file names

    /** A document number as a file name: {@code KP/K1/2026/0001 → KP_K1_2026_0001.pdf}. */
    public static String fileName(String number) {
        return number.replaceAll("[^A-Za-z0-9._-]", "_") + ".pdf";
    }

    /**
     * A counterparty name as a safe file name part: Polish letters lose their marks, every other character becomes
     * {@code _} (runs and the ends trimmed), at most 30 characters; {@code kontrahent} when nothing is left.
     */
    public static String asciiShort(String name) {
        String s = name == null ? "" : name.replace('ł', 'l').replace('Ł', 'L');
        s = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        s = s.replaceAll("[^A-Za-z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (s.length() > SHORT_NAME_MAX) {
            s = s.substring(0, SHORT_NAME_MAX).replaceAll("_+$", "");
        }
        return s.isEmpty() ? "kontrahent" : s;
    }

    // ------------------------------------------------------------------------------------------ building blocks

    Paragraph para(String text, Font font) {
        return new Paragraph(clean(text), font);
    }

    Paragraph spacer() {
        return new Paragraph(" ", small);
    }

    PdfPCell head(String text, int align) {
        PdfPCell c = new PdfPCell(new Phrase(clean(text), bold));
        c.setBackgroundColor(HEAD);
        c.setBorderColor(GRID);
        c.setHorizontalAlignment(align);
        c.setPadding(4);
        return c;
    }

    PdfPCell cell(String text, int align) {
        return cell(text, align, regular);
    }

    PdfPCell cell(String text, int align, Font font) {
        PdfPCell c = new PdfPCell(new Phrase(clean(text), font));
        c.setHorizontalAlignment(align);
        c.setBorderColor(GRID);
        c.setPadding(4);
        // an amount or a date never wraps at its spaces; text cells wrap by default
        c.setNoWrap(align == Element.ALIGN_RIGHT);
        return c;
    }

    /** A cell without borders holding a block of paragraphs, for the party blocks. */
    PdfPCell block(String label, java.util.List<String> lines) {
        PdfPCell c = new PdfPCell();
        c.setBorderColor(GRID);
        c.setPadding(6);
        c.addElement(para(label, bold));
        lines.stream().filter(l -> l != null && !l.isBlank()).forEach(l -> c.addElement(para(l, regular)));
        return c;
    }

    /** Name, address and NIP lines of the issuing company. */
    static java.util.List<String> companyLines(CompanyProfile c) {
        return addressLines(c.getName(), c.getStreet(), c.getPostalCode(), c.getCity(), c.getCountry(), c.getAddress(),
                c.getNip());
    }

    /**
     * Name, then the structured address (street; postal code and town) or, without one, the one-line address, a
     * foreign country code, then {@code NIP: …}. Null or blank parts are left out.
     */
    static java.util.List<String> addressLines(String name, String street, String postalCode, String city,
                                               String country, String oneLine, String nip) {
        java.util.List<String> out = new java.util.ArrayList<>();
        out.add(name);
        String town = String.join(" ", Stream.of(postalCode, city).filter(s -> s != null && !s.isBlank()).toList());
        boolean structured = (street != null && !street.isBlank()) || !town.isEmpty();
        if (structured) {
            out.add(street);
            out.add(town);
        } else {
            out.add(oneLine);
        }
        if (country != null && !country.isBlank() && !"PL".equalsIgnoreCase(country.trim())) {
            out.add(country.trim().toUpperCase(Locale.ROOT));
        }
        if (nip != null && !nip.isBlank()) {
            out.add("NIP: " + nip);
        }
        return out;
    }
}
