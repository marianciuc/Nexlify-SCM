package com.marianciuc.nexifly.billing.settlement.pdf;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.CounterpartyCard;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.OpenItemView;

/**
 * Wezwanie do zapłaty (spec section 8): place and date, creditor, debtor, the overdue invoices, the total, the
 * deadline and the account. Statutory interest is only reserved in words, with no amount (spec 5.11.4: the estimate
 * is not a document). Not stored; drawn on every request.
 */
public final class DunningLetterPdf {

    private static final float MARGIN = 48f;
    private static final String INTEREST = "Zastrzegamy sobie prawo do naliczenia odsetek ustawowych za opóźnienie"
            + " w transakcjach handlowych.";

    private DunningLetterPdf() {
    }

    /**
     * @param place the town printed before the date (the creditor's city), may be {@code null}
     * @param iban  the creditor's account; blank prints "na rachunek wskazany na fakturze"
     */
    public record DunningLetter(CompanyProfile creditor, CounterpartyCard debtor, LocalDate date, String place,
                                int deadlineDays, LocalDate deadline, String iban, List<OpenItemView> items,
                                BigDecimal total) {
    }

    public static byte[] render(DunningLetter l) {
        SettlementPdf p = new SettlementPdf();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, MARGIN, MARGIN, MARGIN, MARGIN);
        try {
            PdfWriter.getInstance(doc, bytes);
            doc.addTitle("Wezwanie do zapłaty");
            doc.addCreator("Nexlify billing");
            doc.open();

            String when = SettlementPdf.day(l.date());
            Paragraph placeDate = p.para(l.place() == null || l.place().isBlank() ? when : l.place().strip() + ", "
                    + when, p.regular);
            placeDate.setAlignment(Element.ALIGN_RIGHT);
            doc.add(placeDate);
            doc.add(p.spacer());

            PdfPTable parties = new PdfPTable(2);
            parties.setWidthPercentage(100);
            parties.addCell(p.block("Wierzyciel", SettlementPdf.companyLines(l.creditor())));
            CounterpartyCard d = l.debtor();
            parties.addCell(p.block("Dłużnik", SettlementPdf.addressLines(d.name(), d.street(), d.postalCode(),
                    d.city(), d.country(), null, d.nip())));
            doc.add(parties);
            doc.add(p.spacer());
            doc.add(p.spacer());

            Paragraph heading = p.para("WEZWANIE DO ZAPŁATY", p.title);
            heading.setAlignment(Element.ALIGN_CENTER);
            doc.add(heading);
            doc.add(p.spacer());

            String account = l.iban() == null || l.iban().isBlank() ? "na rachunek wskazany na fakturze"
                    : "na rachunek " + l.iban().strip();
            Paragraph demand = p.para("Wzywamy do zapłaty kwoty " + SettlementPdf.zl(l.total()) + " w terminie "
                    + l.deadlineDays() + " dni od otrzymania wezwania, tj. do " + SettlementPdf.day(l.deadline())
                    + ", " + account + ", tytułem następujących zaległych należności:", p.regular);
            demand.setLeading(14);
            doc.add(demand);
            doc.add(p.spacer());
            doc.add(table(p, l));
            doc.add(p.spacer());
            Paragraph interest = p.para(INTEREST, p.regular);
            interest.setLeading(14);
            doc.add(interest);
            doc.add(p.spacer());
            doc.add(p.spacer());
            doc.add(signature(p));
        } catch (DocumentException ex) {
            throw new IllegalStateException("PDF rendering failed for the payment demand", ex);
        } finally {
            doc.close();
        }
        return bytes.toByteArray();
    }

    private static PdfPTable table(SettlementPdf p, DunningLetter l) throws DocumentException {
        PdfPTable t = new PdfPTable(new float[] {2.6f, 1.6f, 1.6f, 1.2f, 1.8f});
        t.setWidthPercentage(100);
        t.setHeaderRows(1);
        t.addCell(p.head("Nr faktury", Element.ALIGN_LEFT));
        t.addCell(p.head("Data wystawienia", Element.ALIGN_LEFT));
        t.addCell(p.head("Termin płatności", Element.ALIGN_LEFT));
        t.addCell(p.head("Dni po terminie", Element.ALIGN_RIGHT));
        t.addCell(p.head("Kwota do zapłaty", Element.ALIGN_RIGHT));
        for (OpenItemView i : l.items()) {
            t.addCell(p.cell(i.number(), Element.ALIGN_LEFT));
            t.addCell(p.cell(i.issueDate(), Element.ALIGN_LEFT));
            t.addCell(p.cell(i.dueDate(), Element.ALIGN_LEFT));
            t.addCell(p.cell(i.daysOverdue() == null ? "" : String.valueOf(i.daysOverdue()), Element.ALIGN_RIGHT));
            t.addCell(p.cell(SettlementPdf.money(new BigDecimal(i.open())), Element.ALIGN_RIGHT));
        }
        PdfPCell label = p.cell("Razem", Element.ALIGN_RIGHT, p.bold);
        label.setColspan(4);
        t.addCell(label);
        t.addCell(p.cell(SettlementPdf.zl(l.total()), Element.ALIGN_RIGHT, p.bold));
        return t;
    }

    private static PdfPTable signature(SettlementPdf p) {
        PdfPTable t = new PdfPTable(new float[] {1.4f, 1f});
        t.setWidthPercentage(100);
        PdfPCell blank = new PdfPCell();
        blank.setBorder(Rectangle.NO_BORDER);
        blank.setFixedHeight(40f);
        t.addCell(blank);
        PdfPCell blank2 = new PdfPCell();
        blank2.setBorder(Rectangle.NO_BORDER);
        blank2.setFixedHeight(40f);
        t.addCell(blank2);
        PdfPCell gap = new PdfPCell();
        gap.setBorder(Rectangle.NO_BORDER);
        t.addCell(gap);
        PdfPCell sign = new PdfPCell(new com.lowagie.text.Phrase("podpis i pieczęć wierzyciela", p.small));
        sign.setBorder(Rectangle.TOP);
        sign.setHorizontalAlignment(Element.ALIGN_CENTER);
        t.addCell(sign);
        return t;
    }
}
