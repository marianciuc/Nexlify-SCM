package com.marianciuc.nexifly.billing.settlement.pdf;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfWriter;
import com.lowagie.text.pdf.draw.DottedLineSeparator;
import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.invoice.PolishAmountWords;
import com.marianciuc.nexifly.billing.settlement.EntryStatus;
import com.marianciuc.nexifly.billing.settlement.PaymentDirection;
import com.marianciuc.nexifly.billing.settlement.PaymentEntry;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.AllocationView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.DocRef;
import com.marianciuc.nexifly.billing.settlement.cash.CashRegister;

/**
 * KP (dowód wpłaty) and KW (dowód wypłaty) on one A4 sheet, two copies, "ORYGINAŁ" and "KOPIA", cut apart along a
 * dotted line (spec section 8). Drawn from the stored entry on every request: a cancelled document shows
 * "ANULOWANY" and the reason, a reversed one "STORNOWANY dokumentem …", a storno "Storno dokumentu …". At most
 * {@value #MAX_TITLE_ROWS} invoices are listed in the title (the rest as "i N więcej"), so both copies stay on the
 * sheet.
 */
public final class CashDocumentPdf {

    static final int MAX_TITLE_ROWS = 12;
    private static final float MARGIN = 28f;
    private static final Color WATERMARK = new Color(0xF4, 0xDA, 0xDA);

    private CashDocumentPdf() {
    }

    /**
     * @param allocations the entry's allocations (live ones are listed in the title, released ones are ignored)
     * @param reverses    the document this storno reverses, or {@code null}
     * @param reversedBy  the posted storno of this document, or {@code null}
     */
    public static byte[] render(PaymentEntry e, List<AllocationView> allocations, CompanyProfile company,
                                CashRegister register, DocRef reverses, DocRef reversedBy) {
        SettlementPdf p = new SettlementPdf();
        boolean in = e.getDirection() == PaymentDirection.IN;
        boolean cancelled = e.getStatus() == EntryStatus.CANCELLED;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, MARGIN, MARGIN, MARGIN, MARGIN);
        try {
            PdfWriter writer = PdfWriter.getInstance(doc, out);
            if (cancelled) {
                writer.setPageEvent(new Stamp(p, "ANULOWANY"));
            }
            doc.addTitle(e.getNumber());
            doc.addCreator("Nexlify billing");
            doc.open();
            doc.add(copy(p, "ORYGINAŁ", e, in, cancelled, allocations, company, register, reverses, reversedBy));
            Paragraph cut = new Paragraph(new com.lowagie.text.Chunk(new DottedLineSeparator()));
            cut.setSpacingBefore(6);
            cut.setSpacingAfter(10);
            doc.add(cut);
            doc.add(copy(p, "KOPIA", e, in, cancelled, allocations, company, register, reverses, reversedBy));
        } catch (DocumentException ex) {
            throw new IllegalStateException("PDF rendering failed for " + e.getNumber(), ex);
        } finally {
            doc.close();
        }
        return out.toByteArray();
    }

    /**
     * One copy as a single-cell table kept together: when the original leaves no room for the whole copy (a long
     * description, reason or names) the KOPIA starts on a new page instead of splitting.
     */
    private static PdfPTable copy(SettlementPdf p, String label, PaymentEntry e, boolean in, boolean cancelled,
                                  List<AllocationView> allocations, CompanyProfile company, CashRegister register,
                                  DocRef reverses, DocRef reversedBy) throws DocumentException {
        PdfPCell cell = new PdfPCell();
        cell.setBorder(Rectangle.NO_BORDER);
        cell.setPadding(0);
        Paragraph copy = p.para(label, p.small);
        copy.setAlignment(Element.ALIGN_RIGHT);
        cell.addElement(copy);
        cell.addElement(p.para(in ? "KP — Dowód wpłaty" : "KW — Dowód wypłaty", p.title));
        cell.addElement(p.para("Nr " + e.getNumber(), p.bold));
        cell.addElement(p.para("Data: " + SettlementPdf.day(e.getPaymentDate()), p.regular));
        cell.addElement(p.para("Kasa: " + register.getCode() + " " + register.getName(), p.regular));
        notes(cell, p, e, cancelled, reverses, reversedBy);
        cell.addElement(p.spacer());

        PdfPTable parties = new PdfPTable(2);
        parties.setWidthPercentage(100);
        parties.addCell(p.block("Firma", SettlementPdf.companyLines(company)));
        parties.addCell(p.block(in ? "Od kogo" : "Komu", partyLines(e)));
        cell.addElement(parties);
        cell.addElement(p.spacer());

        cell.addElement(p.para("Tytułem: " + title(e, allocations), p.regular));
        cell.addElement(p.spacer());
        cell.addElement(p.para("Kwota: " + SettlementPdf.zl(e.getAmount()), p.bold));
        cell.addElement(p.para("Słownie: " + PolishAmountWords.of(e.getAmount()), p.regular));
        cell.addElement(p.spacer());
        cell.addElement(signatures(p, in));
        Paragraph footer = p.para("Wystawiono w systemie Nexlify przez " + orEmpty(e.getCreatedByEmail()) + ", "
                + SettlementPdf.moment(e.getCreatedAt()), p.small);
        footer.setSpacingBefore(4);
        cell.addElement(footer);
        PdfPTable t = new PdfPTable(1);
        t.setWidthPercentage(100);
        t.setKeepTogether(true);
        t.addCell(cell);
        return t;
    }

    private static void notes(PdfPCell doc, SettlementPdf p, PaymentEntry e, boolean cancelled, DocRef reverses,
                              DocRef reversedBy) {
        if (cancelled) {
            doc.addElement(p.para("ANULOWANY", p.alert));
            doc.addElement(p.para("Powód anulowania: " + orEmpty(e.getCancelReason()) + cancelledBy(e), p.regular));
        }
        if (reversedBy != null) {
            doc.addElement(p.para("STORNOWANY dokumentem " + reversedBy.number(), p.alert));
        }
        if (reverses != null) {
            doc.addElement(p.para("Storno dokumentu " + reverses.number(), p.bold));
        }
    }

    private static String cancelledBy(PaymentEntry e) {
        if (e.getCancelledAt() == null) {
            return "";
        }
        return " (" + SettlementPdf.moment(e.getCancelledAt())
                + (e.getCancelledByEmail() == null ? "" : ", " + e.getCancelledByEmail()) + ")";
    }

    private static List<String> partyLines(PaymentEntry e) {
        List<String> lines = new ArrayList<>();
        if (e.getCounterpartyName() != null && !e.getCounterpartyName().isBlank()) {
            lines.add(e.getCounterpartyName());
            lines.add(e.getCounterpartyAddress());
            if (e.getCounterpartyNip() != null && !e.getCounterpartyNip().isBlank()) {
                lines.add("NIP: " + e.getCounterpartyNip());
            }
        } else if (e.getPartyName() != null && !e.getPartyName().isBlank()) {
            lines.add(e.getPartyName());
        } else {
            lines.add("—");
        }
        return lines;
    }

    /** Live allocations ({@code number – amount}, at most {@value #MAX_TITLE_ROWS}) then the description. */
    private static String title(PaymentEntry e, List<AllocationView> allocations) {
        List<String> rows = new ArrayList<>();
        for (AllocationView a : allocations) {
            if ("LIVE".equals(a.status()) && e.getId().toString().equals(a.paymentId()) && a.targetNumber() != null) {
                rows.add(a.targetNumber() + " – " + SettlementPdf.zl(new java.math.BigDecimal(a.amount())));
            }
        }
        List<String> parts = new ArrayList<>(rows.subList(0, Math.min(rows.size(), MAX_TITLE_ROWS)));
        if (rows.size() > MAX_TITLE_ROWS) {
            parts.add("i " + (rows.size() - MAX_TITLE_ROWS) + " więcej");
        }
        if (e.getDescription() != null && !e.getDescription().isBlank()) {
            parts.add(e.getDescription().strip());
        }
        return parts.isEmpty() ? "—" : String.join("; ", parts);
    }

    private static PdfPTable signatures(SettlementPdf p, boolean in) throws DocumentException {
        String[] labels = {"Wystawił", "Sprawdził", "Zatwierdził", "Kasjer", in ? "Wpłacił" : "Otrzymał"};
        float[] widths = new float[labels.length * 2 - 1];
        for (int i = 0; i < widths.length; i++) {
            widths[i] = i % 2 == 0 ? 1f : 0.12f;
        }
        PdfPTable t = new PdfPTable(widths);
        t.setWidthPercentage(100);
        for (int i = 0; i < widths.length; i++) {
            PdfPCell c = new PdfPCell();
            c.setBorder(Rectangle.NO_BORDER);
            c.setFixedHeight(26f);
            t.addCell(c);
        }
        for (int i = 0; i < widths.length; i++) {
            boolean label = i % 2 == 0;
            PdfPCell c = new PdfPCell(new com.lowagie.text.Phrase(label ? SettlementPdf.clean(labels[i / 2]) : "",
                    p.small));
            c.setBorder(label ? Rectangle.TOP : Rectangle.NO_BORDER);
            c.setHorizontalAlignment(Element.ALIGN_CENTER);
            t.addCell(c);
        }
        return t;
    }

    /** The diagonal stamp on both halves of every page, under the content (a long document may take two pages). */
    private static final class Stamp extends PdfPageEventHelper {
        private final SettlementPdf p;
        private final String text;

        Stamp(SettlementPdf p, String text) {
            this.p = p;
            this.text = text;
        }

        @Override
        public void onEndPage(PdfWriter writer, Document document) {
            PdfContentByte cb = writer.getDirectContentUnder();
            float w = PageSize.A4.getWidth();
            float h = PageSize.A4.getHeight();
            for (float y : new float[] {h * 0.74f, h * 0.26f}) {
                cb.saveState();
                cb.beginText();
                cb.setFontAndSize(p.boldBase, 60);
                cb.setColorFill(WATERMARK);
                cb.showTextAligned(Element.ALIGN_CENTER, text, w / 2, y, 28);
                cb.endText();
                cb.restoreState();
            }
        }
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }
}
