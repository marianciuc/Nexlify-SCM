package com.marianciuc.nexifly.billing.invoice;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.springframework.stereotype.Component;

/**
 * Faktura VAT PDF (vault 11 §5, art. 106e): number, issue and sale dates, both parties with NIP and address,
 * lines (name, unit, qty, net unit price, VAT rate, net/VAT/gross), totals per VAT rate, amount due in words,
 * payment term, method and bank account. Helvetica with Cp1250 covers Polish characters without embedding fonts.
 */
@Component
public class InvoicePdfRenderer {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final Color GRID = new Color(0xD0, 0xD4, 0xDA);
    private static final Color HEAD = new Color(0xF2, 0xF4, 0xF7);

    private final Font regular;
    private final Font bold;
    private final Font small;
    private final Font title;

    public InvoicePdfRenderer() {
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

    private static ConflictException notAvailable(Invoice inv) {
        return new ConflictException(BillingErrors.INVOICE_PDF_NOT_AVAILABLE,
                "No PDF for " + inv.getKind() + " invoice " + inv.getNumber());
    }

    public byte[] render(Invoice inv, Invoice corrected) {
        if (inv.getKind().isDirect()) {
            throw notAvailable(inv);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, 36, 36, 36, 36);
        try {
            PdfWriter.getInstance(doc, out);
            doc.addTitle(inv.getNumber());
            doc.addCreator("Nexlify billing");
            doc.open();

            String heading = switch (inv.getKind()) {
                case CORRECTION -> "FAKTURA KORYGUJĄCA";
                case GOODS, TRANSPORT, COMMISSION -> "FAKTURA VAT";
                case PROFORMA, ADVANCE, DIRECT, DIRECT_CORRECTION -> throw notAvailable(inv);
            };
            doc.add(new Paragraph(heading + " nr " + inv.getNumber(), title));
            if (corrected != null) {
                doc.add(new Paragraph("Korekta faktury nr " + corrected.getNumber() + " z dnia "
                        + date(corrected) + (inv.getReason() != null ? " — przyczyna: " + inv.getReason() : ""), regular));
            }
            doc.add(new Paragraph("Data wystawienia: " + DATE.format(inv.getIssuedAt().atZone(NexlifyTime.ZONE))
                    + "    Data sprzedaży: " + inv.getSaleDate(), regular));
            if (inv.getOrderNumber() != null) {
                doc.add(new Paragraph("Zamówienie: " + inv.getOrderNumber(), regular));
            }
            if (inv.getPeriod() != null) {
                doc.add(new Paragraph("Okres rozliczeniowy: " + inv.getPeriod(), regular));
            }
            doc.add(spacer());

            PdfPTable parties = new PdfPTable(2);
            parties.setWidthPercentage(100);
            parties.addCell(party("Sprzedawca", inv.getIssuerName(), inv.getIssuerAddress(), inv.getIssuerNip()));
            parties.addCell(party("Nabywca", inv.getBuyerName(), inv.getBuyerAddress(), inv.getBuyerNip()));
            doc.add(parties);
            doc.add(spacer());

            PdfPTable lines = new PdfPTable(new float[]{0.5f, 4.2f, 0.9f, 0.7f, 1.3f, 0.8f, 1.3f, 1.1f, 1.3f});
            lines.setWidthPercentage(100);
            for (String h : List.of("Lp.", "Nazwa towaru / usługi", "Ilość", "J.m.", "Cena netto", "VAT %",
                    "Wartość netto", "Kwota VAT", "Wartość brutto")) {
                lines.addCell(head(h));
            }
            Map<BigDecimal, BigDecimal> byRate = new TreeMap<>();
            for (InvoiceLine l : inv.getLines()) {
                lines.addCell(cell(String.valueOf(l.getLineNo()), Element.ALIGN_RIGHT));
                lines.addCell(cell(l.getName(), Element.ALIGN_LEFT));
                lines.addCell(cell(l.getQuantity().stripTrailingZeros().toPlainString(), Element.ALIGN_RIGHT));
                lines.addCell(cell(l.getUnit(), Element.ALIGN_LEFT));
                lines.addCell(cell(Amounts.str(l.getUnitPriceNet()), Element.ALIGN_RIGHT));
                lines.addCell(cell(l.getVatRate().stripTrailingZeros().toPlainString(), Element.ALIGN_RIGHT));
                lines.addCell(cell(Amounts.str(l.getNet()), Element.ALIGN_RIGHT));
                lines.addCell(cell(Amounts.str(l.getVat()), Element.ALIGN_RIGHT));
                lines.addCell(cell(Amounts.str(l.getGross()), Element.ALIGN_RIGHT));
                byRate.merge(l.getVatRate().stripTrailingZeros(), l.getNet(), BigDecimal::add);
            }
            doc.add(lines);
            doc.add(spacer());

            PdfPTable summary = new PdfPTable(new float[]{1.2f, 1.4f, 1.4f, 1.4f});
            summary.setWidthPercentage(55);
            summary.setHorizontalAlignment(Element.ALIGN_RIGHT);
            for (String h : List.of("Stawka VAT", "Netto", "VAT", "Brutto")) {
                summary.addCell(head(h));
            }
            for (Map.Entry<BigDecimal, BigDecimal> e : byRate.entrySet()) {
                BigDecimal net = Amounts.scale(e.getValue());
                BigDecimal vat = Amounts.percentOf(net, e.getKey());
                summary.addCell(cell(e.getKey().toPlainString() + " %", Element.ALIGN_RIGHT));
                summary.addCell(cell(Amounts.str(net), Element.ALIGN_RIGHT));
                summary.addCell(cell(Amounts.str(vat), Element.ALIGN_RIGHT));
                summary.addCell(cell(Amounts.str(net.add(vat)), Element.ALIGN_RIGHT));
            }
            summary.addCell(headCell("Razem"));
            summary.addCell(cellBold(Amounts.str(inv.getNet())));
            summary.addCell(cellBold(Amounts.str(inv.getVat())));
            summary.addCell(cellBold(Amounts.str(inv.getGross())));
            doc.add(summary);
            doc.add(spacer());

            String dueLabel = inv.getKind() == InvoiceKind.CORRECTION ? "Kwota korekty: " : "Do zapłaty: ";
            doc.add(new Paragraph(dueLabel + Amounts.str(inv.getGross()) + " PLN", bold));
            doc.add(new Paragraph("Słownie: " + PolishAmountWords.of(inv.getGross()), regular));
            if (inv.getDueAt() != null) {
                doc.add(new Paragraph("Termin płatności: " + DATE.format(inv.getDueAt().atZone(NexlifyTime.ZONE))
                        + "    Forma płatności: przelew / płatność online (Stripe)", regular));
            }
            if (inv.getIssuerIban() != null && !inv.getIssuerIban().isBlank()) {
                doc.add(new Paragraph("Rachunek bankowy: " + inv.getIssuerIban(), regular));
            }
            doc.add(spacer());
            doc.add(new Paragraph("Dokument wygenerowany elektronicznie w systemie Nexlify. KSeF: poza zakresem (OQ-3).", small));
        } catch (DocumentException e) {
            throw new IllegalStateException("PDF rendering failed for " + inv.getNumber(), e);
        } finally {
            doc.close();
        }
        return out.toByteArray();
    }

    private String date(Invoice inv) {
        return DATE.format(inv.getIssuedAt().atZone(NexlifyTime.ZONE));
    }

    private PdfPCell party(String label, String name, String address, String nip) {
        PdfPCell c = new PdfPCell();
        c.setBorderColor(GRID);
        c.setPadding(6);
        c.addElement(new Paragraph(label, bold));
        c.addElement(new Paragraph(name, regular));
        if (address != null && !address.isBlank()) {
            c.addElement(new Paragraph(address, regular));
        }
        c.addElement(new Paragraph("NIP: " + nip, regular));
        return c;
    }

    private PdfPCell head(String text) {
        PdfPCell c = new PdfPCell(new Phrase(text, bold));
        c.setBackgroundColor(HEAD);
        c.setBorderColor(GRID);
        c.setPadding(4);
        return c;
    }

    private PdfPCell headCell(String text) {
        return head(text);
    }

    private PdfPCell cell(String text, int align) {
        PdfPCell c = new PdfPCell(new Phrase(text == null ? "" : text, regular));
        c.setHorizontalAlignment(align);
        c.setBorderColor(GRID);
        c.setPadding(4);
        return c;
    }

    private PdfPCell cellBold(String text) {
        PdfPCell c = new PdfPCell(new Phrase(text, bold));
        c.setHorizontalAlignment(Element.ALIGN_RIGHT);
        c.setBorderColor(GRID);
        c.setPadding(4);
        return c;
    }

    private static Paragraph spacer() {
        return new Paragraph(" ");
    }
}
