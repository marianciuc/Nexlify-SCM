package com.marianciuc.nexifly.billing.settlement.pdf;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.List;

import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.PageSize;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfWriter;
import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.CashReportView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.ReportLine;
import com.marianciuc.nexifly.billing.settlement.cash.CashReport;

/**
 * Raport kasowy (RK), A4 portrait (spec section 8): the register, the period, the documents by date then number
 * (a cancelled one with "anulowany" and no amounts), the turnover, the opening and the closing balance.
 *
 * <p>A REOPENED report is a draft: its stored totals are the last closing's snapshot while its lines are read live, so
 * after a document is added they would contradict each other. It therefore prints the banner "RAPORT OTWARTY
 * PONOWNIE …" and "RAPORT ROBOCZY", and its turnover and closing balance are computed from the lines shown (the
 * closing marked "(roboczo)"). A CLOSED report prints its stored figures.
 */
public final class CashReportPdf {

    private static final float MARGIN = 36f;

    private CashReportPdf() {
    }

    public static byte[] render(CashReportView r, CompanyProfile company) {
        SettlementPdf p = new SettlementPdf();
        boolean reopened = CashReport.REOPENED.equals(r.status());
        List<ReportLine> lines = r.lines() == null ? List.of() : r.lines();
        BigDecimal opening = new BigDecimal(r.openingBalance());
        BigDecimal in = new BigDecimal(r.totalIn());
        BigDecimal out = new BigDecimal(r.totalOut());
        BigDecimal closing = new BigDecimal(r.closingBalance());
        if (reopened) {
            in = BigDecimal.ZERO;
            out = BigDecimal.ZERO;
            for (ReportLine l : lines) {
                in = l.in() == null ? in : in.add(new BigDecimal(l.in()));
                out = l.out() == null ? out : out.add(new BigDecimal(l.out()));
            }
            closing = opening.add(in).subtract(out);
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, MARGIN, MARGIN, MARGIN, MARGIN + 10);
        try {
            PdfWriter writer = PdfWriter.getInstance(doc, bytes);
            writer.setPageEvent(new PageNumbers(p));
            doc.addTitle(r.number());
            doc.addCreator("Nexlify billing");
            doc.open();

            doc.add(p.para("Raport kasowy nr " + r.number(), p.title));
            doc.add(p.para("Kasa: " + r.registerCode() + " " + r.registerName(), p.bold));
            doc.add(p.para("Okres: od " + r.periodFrom() + " do " + r.periodTo(), p.regular));
            if (reopened) {
                doc.add(p.para("RAPORT OTWARTY PONOWNIE " + SettlementPdf.dayOf(r.reopenedAt()) + ", przyczyna: "
                        + (r.reopenReason() == null ? "" : r.reopenReason()), p.alert));
                doc.add(p.para("RAPORT ROBOCZY: obroty i stan kasy liczone z dokumentów widocznych poniżej; raport nie"
                        + " jest zatwierdzony.", p.alert));
            }
            doc.add(p.spacer());
            PdfPTable firm = new PdfPTable(1);
            firm.setWidthPercentage(45);
            firm.setHorizontalAlignment(Element.ALIGN_LEFT);
            firm.addCell(p.block("Firma", SettlementPdf.companyLines(company)));
            doc.add(firm);
            doc.add(p.spacer());

            doc.add(table(p, lines, opening, in, out, closing, reopened));
            doc.add(p.spacer());
            doc.add(signatures(p, r, reopened));
        } catch (DocumentException ex) {
            throw new IllegalStateException("PDF rendering failed for " + r.number(), ex);
        } finally {
            doc.close();
        }
        return bytes.toByteArray();
    }

    private static PdfPTable table(SettlementPdf p, List<ReportLine> lines, BigDecimal opening, BigDecimal in,
                                   BigDecimal out, BigDecimal closing, boolean reopened) throws DocumentException {
        PdfPTable t = new PdfPTable(new float[] {0.6f, 1.3f, 2.3f, 4.2f, 1.6f, 1.6f});
        t.setWidthPercentage(100);
        t.setHeaderRows(1);
        t.addCell(p.head("Lp.", Element.ALIGN_RIGHT));
        t.addCell(p.head("Data", Element.ALIGN_LEFT));
        t.addCell(p.head("Nr dowodu", Element.ALIGN_LEFT));
        t.addCell(p.head("Treść operacji (kontrahent / tytuł)", Element.ALIGN_LEFT));
        t.addCell(p.head("Przychód", Element.ALIGN_RIGHT));
        t.addCell(p.head("Rozchód", Element.ALIGN_RIGHT));
        int no = 0;
        for (ReportLine l : lines) {
            no++;
            t.addCell(p.cell(String.valueOf(no), Element.ALIGN_RIGHT));
            t.addCell(p.cell(l.date(), Element.ALIGN_LEFT));
            t.addCell(p.cell(l.number(), Element.ALIGN_LEFT));
            t.addCell(p.cell(content(l), Element.ALIGN_LEFT));
            t.addCell(p.cell(l.in() == null ? "" : SettlementPdf.money(new BigDecimal(l.in())), Element.ALIGN_RIGHT));
            t.addCell(p.cell(l.out() == null ? "" : SettlementPdf.money(new BigDecimal(l.out())), Element.ALIGN_RIGHT));
        }
        if (lines.isEmpty()) {
            PdfPCell none = p.cell("Brak dokumentów w okresie", Element.ALIGN_LEFT);
            none.setColspan(6);
            t.addCell(none);
        }
        t.addCell(span(p.cell("Obroty", Element.ALIGN_RIGHT, p.bold), 4));
        t.addCell(p.cell(SettlementPdf.money(in), Element.ALIGN_RIGHT, p.bold));
        t.addCell(p.cell(SettlementPdf.money(out), Element.ALIGN_RIGHT, p.bold));
        t.addCell(span(p.cell("Stan poprzedni", Element.ALIGN_RIGHT, p.bold), 4));
        t.addCell(span(p.cell(SettlementPdf.money(opening), Element.ALIGN_RIGHT, p.bold), 2));
        t.addCell(span(p.cell("Stan kasy na koniec okresu" + (reopened ? " (roboczo)" : ""), Element.ALIGN_RIGHT,
                p.bold), 4));
        t.addCell(span(p.cell(SettlementPdf.money(closing), Element.ALIGN_RIGHT, p.bold), 2));
        return t;
    }

    private static PdfPCell span(PdfPCell c, int cols) {
        c.setColspan(cols);
        return c;
    }

    private static String content(ReportLine l) {
        StringBuilder s = new StringBuilder();
        if (l.party() != null && !l.party().isBlank()) {
            s.append(l.party());
        }
        if (l.description() != null && !l.description().isBlank()) {
            s.append(s.isEmpty() ? "" : " / ").append(l.description());
        }
        if (l.cancelled()) {
            s.append(s.isEmpty() ? "" : " — ").append("anulowany");
        }
        return s.toString();
    }

    private static PdfPTable signatures(SettlementPdf p, CashReportView r, boolean reopened) throws DocumentException {
        PdfPTable t = new PdfPTable(new float[] {1f, 0.3f, 1f});
        t.setWidthPercentage(80);
        t.setKeepTogether(true);
        for (int i = 0; i < 3; i++) {
            PdfPCell c = new PdfPCell();
            c.setBorder(Rectangle.NO_BORDER);
            c.setFixedHeight(30f);
            t.addCell(c);
        }
        // a draft carries no preparer: the e-mail is the one who closed the earlier, now void, closing
        String made = "Sporządził" + (reopened || r.closedByEmail() == null ? "" : ": " + r.closedByEmail());
        t.addCell(sign(p, made));
        PdfPCell gap = new PdfPCell();
        gap.setBorder(Rectangle.NO_BORDER);
        t.addCell(gap);
        t.addCell(sign(p, "Zatwierdził"));
        return t;
    }

    private static PdfPCell sign(SettlementPdf p, String label) {
        PdfPCell c = new PdfPCell(new com.lowagie.text.Phrase(SettlementPdf.clean(label), p.small));
        c.setBorder(Rectangle.TOP);
        c.setHorizontalAlignment(Element.ALIGN_CENTER);
        return c;
    }

    /** "Strona n" at the foot of every page. */
    private static final class PageNumbers extends PdfPageEventHelper {
        private final SettlementPdf p;

        PageNumbers(SettlementPdf p) {
            this.p = p;
        }

        @Override
        public void onEndPage(PdfWriter writer, Document document) {
            PdfContentByte cb = writer.getDirectContent();
            cb.saveState();
            cb.beginText();
            cb.setFontAndSize(p.boldBase, 7.5f);
            cb.showTextAligned(Element.ALIGN_CENTER, "Strona " + writer.getPageNumber(),
                    (document.right() + document.left()) / 2, document.bottom() - 18, 0);
            cb.endText();
            cb.restoreState();
        }
    }
}
