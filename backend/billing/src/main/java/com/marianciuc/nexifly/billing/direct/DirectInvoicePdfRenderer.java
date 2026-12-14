package com.marianciuc.nexifly.billing.direct;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.Image;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.RateTotalView;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceLine;
import com.marianciuc.nexifly.billing.invoice.InvoicePdfPort;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.KsefStatus;
import com.marianciuc.nexifly.billing.invoice.PolishAmountWords;
import com.marianciuc.nexifly.billing.ksef.KsefQr;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/**
 * PDF of the invoices a company issues from its sales orders (PROFORMA, ADVANCE, DIRECT incl. the settlement invoice,
 * DIRECT_CORRECTION). Every amount is read from what was stored at issue and never recomputed: the per-rate totals
 * from {@code invoice_rate_totals} (for a settlement invoice the full delivered value; the header is the amount due),
 * the advance deductions from {@code invoice_advances}, the correction's "before" and "after" from its stored rows. An
 * invoice issued before V3 has no rate rows: its groups are then derived from its lines, as the views do. Helvetica
 * with Cp1250 covers Polish letters without embedding fonts. The KSeF number and the QR code appear only for an
 * accepted invoice with a stored {@code xml_sha256}.
 */
@Component
public class DirectInvoicePdfRenderer implements InvoicePdfPort {

    /** Edge of the printed QR image in points (35 mm with the 4-module quiet zone, the code body itself about 30 mm; KSeF wants it at 25 mm or more). */
    static final float QR_POINTS = 100f;
    private static final int QR_PIXELS = 400;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final Color GRID = new Color(0xD0, 0xD4, 0xDA);
    private static final Color HEAD = new Color(0xF2, 0xF4, 0xF7);
    private static final String DASH = "—";

    private final InvoiceRateTotals rateTotals;
    private final InvoiceAdvanceRepository advances;
    private final InvoiceRepository invoices;
    private final KsefQr qr;
    private final Font regular;
    private final Font bold;
    private final Font small;
    private final Font title;

    public DirectInvoicePdfRenderer(InvoiceRateTotals rateTotals, InvoiceAdvanceRepository advances,
                                    InvoiceRepository invoices, KsefQr qr) {
        this.rateTotals = rateTotals;
        this.advances = advances;
        this.invoices = invoices;
        this.qr = qr;
        try {
            BaseFont base = BaseFont.createFont(BaseFont.HELVETICA, BaseFont.CP1250, BaseFont.NOT_EMBEDDED);
            BaseFont baseBold = BaseFont.createFont(BaseFont.HELVETICA_BOLD, BaseFont.CP1250, BaseFont.NOT_EMBEDDED);
            regular = new Font(base, 9);
            small = new Font(base, 7.5f);
            bold = new Font(baseBold, 9);
            title = new Font(baseBold, 15);
        } catch (Exception e) {
            throw new IllegalStateException("PDF fonts unavailable", e);
        }
    }

    @Override
    public boolean supports(Invoice inv) {
        return inv.getKind().isDirect();
    }

    /** KSeF state the PDF shows: status, number, error code and whether the QR code can be drawn. */
    @Override
    public String freshness(Invoice inv) {
        return (inv.getKsefStatus() == null ? "" : inv.getKsefStatus().name()) + "|"
                + (inv.getKsefNumber() == null ? "" : inv.getKsefNumber()) + "|"
                + (inv.getKsefErrorCode() == null ? "" : inv.getKsefErrorCode()) + "|"
                + (inv.getXmlSha256() == null || inv.getXmlSha256().isBlank() ? "-" : "x");
    }

    /** What {@link #checkAccess} lets through, without an exception: for the marketplace seller list (review F3). */
    @Override
    public boolean readable(Invoice inv) {
        CurrentUser user = TenantContext.require();
        return inv.getIssuerCompanyId() != null && inv.getIssuerCompanyId().equals(user.companyId())
                && user.roles().stream().anyMatch(DirectInvoiceRoles.READ_ROLES::contains);
    }

    /** As the XML and the UPO of a direct invoice: its issuer's company only (else 404), with a READ role (else 403). */
    @Override
    public void checkAccess(Invoice inv) {
        CurrentUser user = TenantContext.require();
        if (inv.getIssuerCompanyId() == null || !inv.getIssuerCompanyId().equals(user.companyId())) {
            throw new NotFoundException("Invoice " + inv.getNumber());
        }
        if (user.roles().stream().noneMatch(DirectInvoiceRoles.READ_ROLES::contains)) {
            throw new AccessDeniedException("Access Denied");
        }
    }

    @Override
    public byte[] render(Invoice inv) {
        String faKind = inv.getKind() == InvoiceKind.PROFORMA ? null : Fa3Mapper.faKind(inv);
        boolean correction = inv.getKind() == InvoiceKind.DIRECT_CORRECTION;
        boolean settlement = "ROZ".equals(faKind);
        List<RateTotalView> rates = rates(inv, correction);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, 36, 36, 36, 36);
        try {
            PdfWriter.getInstance(doc, out);
            doc.addTitle(inv.getNumber());
            doc.addCreator("Nexlify billing");
            doc.open();

            doc.add(para(heading(inv) + " nr " + inv.getNumber(), title));
            if (inv.getKind() == InvoiceKind.PROFORMA) {
                doc.add(para("Dokument nie jest fakturą VAT", bold));
            }
            if (correction) {
                correctionHeader(doc, inv);
            }
            doc.add(para("Data wystawienia: " + date(inv.getIssuedAt()), regular));
            if (inv.getSaleDateFrom() != null) {
                doc.add(para("Okres dostawy: " + inv.getSaleDateFrom() + " – " + inv.getSaleDate(), regular));
            } else {
                doc.add(para("Data sprzedaży: " + inv.getSaleDate(), regular));
            }
            if (inv.getSalesOrderNumber() != null) {
                doc.add(para("Zamówienie: " + inv.getSalesOrderNumber(), regular));
            }
            doc.add(spacer());

            PdfPTable parties = new PdfPTable(2);
            parties.setWidthPercentage(100);
            parties.addCell(party("Sprzedawca", inv.getIssuerName(), inv.getIssuerStreet(), inv.getIssuerPostalCode(),
                    inv.getIssuerCity(), inv.getIssuerCountry(), inv.getIssuerAddress(), inv.getIssuerNip()));
            parties.addCell(party("Nabywca", inv.getBuyerName(), inv.getBuyerStreet(), inv.getBuyerPostalCode(),
                    inv.getBuyerCity(), inv.getBuyerCountry(), inv.getBuyerAddress(), inv.getBuyerNip()));
            doc.add(parties);
            doc.add(spacer());

            doc.add(correction ? correctionLines(inv) : lines(inv));
            doc.add(spacer());

            doc.add(summary(inv, rates, correction, settlement));
            exemption(doc, inv, rates);
            doc.add(spacer());

            if (settlement) {
                doc.add(deductions(inv));
                doc.add(spacer());
            }
            amountDue(doc, inv);
            payment(doc, inv);
            doc.add(spacer());
            ksefBlock(doc, inv);
            doc.add(spacer());
            doc.add(para("Dokument wygenerowany elektronicznie w systemie Nexlify.", small));
        } catch (DocumentException | java.io.IOException e) {
            throw new IllegalStateException("PDF rendering failed for " + inv.getNumber(), e);
        } finally {
            doc.close();
        }
        return out.toByteArray();
    }

    // ------------------------------------------------------------------------------------------ header

    private static String heading(Invoice inv) {
        return switch (inv.getKind()) {
            case PROFORMA -> "FAKTURA PRO FORMA";
            case ADVANCE -> "FAKTURA ZALICZKOWA";
            case DIRECT -> "FAKTURA VAT";
            case DIRECT_CORRECTION -> "FAKTURA KORYGUJĄCA";
            default -> throw new IllegalArgumentException("Not a direct invoice: " + inv.getKind());
        };
    }

    private void correctionHeader(Document doc, Invoice inv) throws DocumentException {
        Invoice original = inv.getCorrectsInvoiceId() == null ? null
                : invoices.findById(inv.getCorrectsInvoiceId()).orElse(null);
        if (original != null) {
            doc.add(para("Korekta faktury nr " + original.getNumber() + " z dnia " + date(original.getIssuedAt()),
                    regular));
            if (original.getKsefNumber() != null && !original.getKsefNumber().isBlank()) {
                doc.add(para("Numer KSeF faktury korygowanej: " + original.getKsefNumber(), regular));
            }
        }
        if (inv.getReason() != null && !inv.getReason().isBlank()) {
            doc.add(para("Przyczyna korekty: " + inv.getReason(), regular));
        }
    }

    // ------------------------------------------------------------------------------------------ lines

    private PdfPTable lines(Invoice inv) {
        PdfPTable t = new PdfPTable(new float[]{0.5f, 4.6f, 1f, 0.8f, 1.4f, 0.9f, 1.5f});
        t.setWidthPercentage(100);
        for (String h : List.of("Lp.", "Nazwa towaru / usługi", "Ilość", "J.m.", "Cena netto", "VAT", "Wartość netto")) {
            t.addCell(head(h));
        }
        for (InvoiceLine l : inv.getLines()) {
            t.addCell(cell(String.valueOf(l.getLineNo()), Element.ALIGN_RIGHT));
            t.addCell(cell(l.getName(), Element.ALIGN_LEFT));
            t.addCell(cell(DirectInvoiceViews.qty(l.getQuantity()), Element.ALIGN_RIGHT));
            t.addCell(cell(l.getUnit(), Element.ALIGN_LEFT));
            // the price of the ORDER unit as stored: never multiplied by a base quantity
            t.addCell(cell(DirectInvoiceViews.price(l.getUnitPriceNet()), Element.ALIGN_RIGHT));
            t.addCell(cell(vatLabel(l.getVatCode()), Element.ALIGN_RIGHT));
            t.addCell(cell(Amounts.str(l.getNet()), Element.ALIGN_RIGHT));
        }
        return t;
    }

    /** Each corrected row twice: its stored state before the correction and after it. */
    private PdfPTable correctionLines(Invoice inv) {
        PdfPTable t = new PdfPTable(new float[]{0.5f, 3.6f, 1.4f, 0.9f, 0.7f, 1.3f, 0.8f, 1.4f});
        t.setWidthPercentage(100);
        for (String h : List.of("Lp.", "Nazwa towaru / usługi", "Stan", "Ilość", "J.m.", "Cena netto", "VAT",
                "Wartość netto")) {
            t.addCell(head(h));
        }
        int no = 0;
        for (InvoiceLine r : inv.getLines()) {
            no++;
            correctionRow(t, String.valueOf(no), r.getName(), "Przed korektą", r.getBeforeQuantity(), r.getUnit(),
                    r.getBeforeUnitPriceNet(), r.getBeforeVatCode(), r.getBeforeNet());
            correctionRow(t, "", "", "Po korekcie", r.getQuantity(), r.getUnit(), r.getUnitPriceNet(), r.getVatCode(),
                    r.getNet());
        }
        return t;
    }

    private void correctionRow(PdfPTable t, String no, String name, String state, BigDecimal qty, String unit,
                               BigDecimal price, String vatCode, BigDecimal net) {
        t.addCell(cell(no, Element.ALIGN_RIGHT));
        t.addCell(cell(name, Element.ALIGN_LEFT));
        t.addCell(cell(state, Element.ALIGN_LEFT));
        t.addCell(cell(DirectInvoiceViews.qty(qty), Element.ALIGN_RIGHT));
        t.addCell(cell(unit, Element.ALIGN_LEFT));
        t.addCell(cell(DirectInvoiceViews.price(price), Element.ALIGN_RIGHT));
        t.addCell(cell(vatLabel(vatCode), Element.ALIGN_RIGHT));
        t.addCell(cell(net == null ? DASH : Amounts.str(net), Element.ALIGN_RIGHT));
    }

    // ------------------------------------------------------------------------------------------ amounts

    /** The stored rate groups; an invoice that has none (issued before V3) falls back to what the views derive. */
    private List<RateTotalView> rates(Invoice inv, boolean correction) {
        List<DirectInvoiceMath.RateTotal> stored = rateTotals.find(inv.getId());
        if (correction) {
            return DirectInvoiceViews.correctionTotals(inv, stored);
        }
        if (stored.isEmpty()) {
            return DirectInvoiceViews.totals(inv);
        }
        return stored.stream().map(t -> new RateTotalView(t.vatCode(), Amounts.str(t.net()), Amounts.str(t.vat()),
                Amounts.str(t.gross()))).toList();
    }

    private PdfPTable summary(Invoice inv, List<RateTotalView> rates, boolean correction, boolean settlement) {
        PdfPTable t = new PdfPTable(new float[]{1.4f, 1.4f, 1.4f, 1.4f});
        t.setWidthPercentage(60);
        t.setHorizontalAlignment(Element.ALIGN_RIGHT);
        for (String h : List.of(correction ? "Stawka VAT (różnica)" : "Stawka VAT", "Netto", "VAT", "Brutto")) {
            t.addCell(head(h));
        }
        BigDecimal net = Amounts.ZERO;
        BigDecimal vat = Amounts.ZERO;
        BigDecimal gross = Amounts.ZERO;
        boolean complete = true;
        for (RateTotalView r : rates) {
            t.addCell(cell(vatLabel(r.vatCode()), Element.ALIGN_RIGHT));
            t.addCell(cell(orDash(r.net()), Element.ALIGN_RIGHT));
            t.addCell(cell(orDash(r.vat()), Element.ALIGN_RIGHT));
            t.addCell(cell(orDash(r.gross()), Element.ALIGN_RIGHT));
            if (r.net() == null || r.vat() == null || r.gross() == null) {
                complete = false;
            } else {
                net = net.add(new BigDecimal(r.net()));
                vat = vat.add(new BigDecimal(r.vat()));
                gross = gross.add(new BigDecimal(r.gross()));
            }
        }
        if (settlement && complete) {
            // the rows hold the full delivered value; the invoice's own amounts are what is due after the advances
            t.addCell(head("Wartość dostawy"));
            t.addCell(cellBold(Amounts.str(net)));
            t.addCell(cellBold(Amounts.str(vat)));
            t.addCell(cellBold(Amounts.str(gross)));
            t.addCell(head("Po rozliczeniu zaliczek"));
        } else {
            t.addCell(head("Razem"));
        }
        t.addCell(cellBold(Amounts.str(inv.getNet())));
        t.addCell(cellBold(Amounts.str(inv.getVat())));
        t.addCell(cellBold(Amounts.str(inv.getGross())));
        return t;
    }

    private void exemption(Document doc, Invoice inv, List<RateTotalView> rates) throws DocumentException {
        boolean zw = rates.stream().anyMatch(r -> "ZW".equals(r.vatCode()))
                || inv.getLines().stream().anyMatch(l -> "ZW".equals(l.getVatCode()));
        if (!zw || inv.getExemptionBasisText() == null || inv.getExemptionBasisText().isBlank()) {
            return;
        }
        String kind = inv.getExemptionBasisKind() == null ? "" : switch (inv.getExemptionBasisKind()) {
            case "USTAWA" -> " (przepis ustawy)";
            case "DYREKTYWA" -> " (przepis dyrektywy 2006/112/WE)";
            case "INNA" -> " (inna podstawa)";
            default -> "";
        };
        doc.add(para("zw – podstawa zwolnienia z VAT" + kind + ": " + inv.getExemptionBasisText(), regular));
    }

    /** What a settlement invoice deducted, per advance invoice, oldest first; none is a valid settlement too. */
    private PdfPTable deductions(Invoice inv) {
        Map<UUID, BigDecimal> byAdvance = new LinkedHashMap<>();
        advances.findByInvoiceId(inv.getId()).forEach(a -> byAdvance.merge(a.getAdvanceInvoiceId(), a.getGross(),
                BigDecimal::add));
        PdfPTable t = new PdfPTable(new float[]{3f, 1.6f});
        t.setWidthPercentage(60);
        t.setHorizontalAlignment(Element.ALIGN_LEFT);
        t.addCell(head("Rozliczenie zaliczek"));
        t.addCell(head("Odliczono (brutto)"));
        if (byAdvance.isEmpty()) {
            t.addCell(cell("brak odliczonych zaliczek", Element.ALIGN_LEFT));
            t.addCell(cell(Amounts.str(Amounts.ZERO), Element.ALIGN_RIGHT));
            return t;
        }
        List<Invoice> advanceInvoices = invoices.findAllById(byAdvance.keySet()).stream()
                .sorted(Comparator.comparing(Invoice::getIssuedAt).thenComparing(Invoice::getNumber)).toList();
        for (Invoice a : advanceInvoices) {
            t.addCell(cell("Faktura zaliczkowa nr " + a.getNumber(), Element.ALIGN_LEFT));
            t.addCell(cell(Amounts.str(byAdvance.get(a.getId())), Element.ALIGN_RIGHT));
        }
        return t;
    }

    private void amountDue(Document doc, Invoice inv) throws DocumentException {
        BigDecimal gross = inv.getGross();
        String label = switch (inv.getKind()) {
            case ADVANCE -> "Kwota zaliczki: ";
            case DIRECT_CORRECTION -> gross.signum() < 0 ? "Kwota korekty (do zwrotu): " : "Kwota korekty (do zapłaty): ";
            default -> "Do zapłaty: ";
        };
        doc.add(para(label + Amounts.str(gross) + " PLN", bold));
        doc.add(para("Słownie: " + PolishAmountWords.of(gross), regular));
        if (inv.getKind() == InvoiceKind.ADVANCE && inv.getAdvancePaidAt() != null) {
            doc.add(para("Data otrzymania zapłaty: " + inv.getAdvancePaidAt(), regular));
        }
    }

    private void payment(Document doc, Invoice inv) throws DocumentException {
        List<String> parts = new ArrayList<>();
        if (inv.getDueAt() != null) {
            parts.add("Termin płatności: " + date(inv.getDueAt()));
        }
        if (inv.getPaymentMethod() != null && !inv.getPaymentMethod().isBlank()) {
            parts.add("Forma płatności: " + methodLabel(inv.getPaymentMethod()));
        }
        if (!parts.isEmpty()) {
            doc.add(para(String.join("    ", parts), regular));
        }
        if (inv.getIssuerIban() != null && !inv.getIssuerIban().isBlank()) {
            doc.add(para("Rachunek bankowy: " + inv.getIssuerIban(), regular));
        }
        if (inv.isSplitPayment()) {
            doc.add(para("Mechanizm podzielonej płatności", bold));
        }
    }

    private static String methodLabel(String method) {
        return switch (method) {
            case "PRZELEW" -> "przelew";
            case "GOTOWKA" -> "gotówka";
            case "KARTA" -> "karta";
            default -> method;
        };
    }

    // ------------------------------------------------------------------------------------------ KSeF

    private void ksefBlock(Document doc, Invoice inv) throws DocumentException, java.io.IOException {
        KsefStatus status = inv.getKsefStatus() == null ? KsefStatus.NOT_APPLICABLE : inv.getKsefStatus();
        String number = inv.getKsefNumber();
        String sellerNip = Fa3Mapper.nip(inv.getIssuerNip());
        if (status == KsefStatus.ACCEPTED && number != null && !number.isBlank() && inv.getXmlSha256() != null
                && !inv.getXmlSha256().isBlank()) {
            doc.add(para("Numer KSeF: " + number, bold));
            String url = qrUrl(inv, sellerNip);
            if (url != null) {
                Image image = Image.getInstance(qr.png(url, QR_PIXELS));
                image.scaleAbsolute(QR_POINTS, QR_POINTS);
                image.setAlignment(Element.ALIGN_LEFT);
                doc.add(image);
                doc.add(para(number, small));
            }
            return;
        }
        doc.add(para(switch (status) {
            case ACCEPTED, PENDING, SENT -> "KSeF: oczekuje na nadanie numeru";
            case REJECTED -> "KSeF: odrzucona (" + (inv.getKsefErrorCode() == null ? DASH : inv.getKsefErrorCode()) + ")";
            case NOT_APPLICABLE -> "KSeF: nie dotyczy (" + notApplicableReason(inv) + ")";
        }, regular));
    }

    /** The verification link, or null when the seller's NIP or the stored hash cannot make one (no QR code then). */
    private String qrUrl(Invoice inv, String sellerNip) {
        if (sellerNip == null) {
            return null;
        }
        try {
            return qr.url(sellerNip, LocalDate.ofInstant(inv.getIssuedAt(), NexlifyTime.ZONE), inv.getXmlSha256());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String notApplicableReason(Invoice inv) {
        if (inv.getKind() == InvoiceKind.PROFORMA) {
            return "pro forma";
        }
        if (inv.getBuyerNip() == null || inv.getBuyerNip().isBlank()) {
            return "nabywca bez NIP";
        }
        return "KSeF wyłączony";
    }

    // ------------------------------------------------------------------------------------------ cells

    private static String date(Instant at) {
        return DATE.format(at.atZone(NexlifyTime.ZONE));
    }

    private static String vatLabel(String code) {
        if (code == null) {
            return DASH;
        }
        return switch (code) {
            case "ZW" -> "zw";
            case "NP" -> "np";
            default -> code + " %";
        };
    }

    private static String orDash(String s) {
        return s == null ? DASH : s;
    }

    private PdfPCell party(String label, String name, String street, String postalCode, String city, String country,
                           String oneLineAddress, String nip) {
        PdfPCell c = new PdfPCell();
        c.setBorderColor(GRID);
        c.setPadding(6);
        c.addElement(para(label, bold));
        c.addElement(para(name, regular));
        String town = String.join(" ", java.util.stream.Stream.of(postalCode, city)
                .filter(s -> s != null && !s.isBlank()).toList());
        boolean structured = (street != null && !street.isBlank()) || !town.isEmpty();
        if (structured) {
            if (street != null && !street.isBlank()) {
                c.addElement(para(street, regular));
            }
            if (!town.isEmpty()) {
                c.addElement(para(town, regular));
            }
        } else if (oneLineAddress != null && !oneLineAddress.isBlank()) {
            c.addElement(para(oneLineAddress, regular));
        }
        if (country != null && !country.isBlank() && !"PL".equalsIgnoreCase(country.trim())) {
            c.addElement(para(country.trim().toUpperCase(java.util.Locale.ROOT), regular));
        }
        if (nip != null && !nip.isBlank()) {
            c.addElement(para("NIP: " + nip, regular));
        }
        return c;
    }

    private PdfPCell head(String text) {
        PdfPCell c = new PdfPCell(new Phrase(clean(text), bold));
        c.setBackgroundColor(HEAD);
        c.setBorderColor(GRID);
        c.setPadding(4);
        return c;
    }

    private PdfPCell cell(String text, int align) {
        PdfPCell c = new PdfPCell(new Phrase(clean(text), regular));
        c.setHorizontalAlignment(align);
        c.setBorderColor(GRID);
        c.setPadding(4);
        return c;
    }

    private PdfPCell cellBold(String text) {
        PdfPCell c = new PdfPCell(new Phrase(clean(text), bold));
        c.setHorizontalAlignment(Element.ALIGN_RIGHT);
        c.setBorderColor(GRID);
        c.setPadding(4);
        return c;
    }

    private static Paragraph para(String text, Font font) {
        return new Paragraph(clean(text), font);
    }

    /**
     * Text as Helvetica Cp1250 can draw it: composed to NFC first (a decomposed "o" + U+0301 is one "ó"), then every
     * character outside Cp1250 becomes one "?", so nothing user-supplied vanishes silently (the font would drop it).
     */
    static String clean(String text) {
        if (text == null) {
            return "";
        }
        java.nio.charset.CharsetEncoder encoder = java.nio.charset.Charset.forName("windows-1250").newEncoder();
        String composed = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC);
        StringBuilder out = new StringBuilder(composed.length());
        composed.codePoints().forEach(cp -> {
            String ch = new String(Character.toChars(cp));
            out.append(encoder.canEncode(ch) ? ch : "?");
        });
        return out.toString();
    }

    private static Paragraph spacer() {
        return new Paragraph(" ");
    }
}
