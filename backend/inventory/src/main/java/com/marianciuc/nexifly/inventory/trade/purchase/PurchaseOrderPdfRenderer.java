package com.marianciuc.nexifly.inventory.trade.purchase;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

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

/**
 * PDF of a purchase order sent to a supplier. Same library and font approach as the stock document PDF (OpenPDF,
 * Helvetica Cp1250: Polish letters without embedded fonts). The ordering company is printed (name, NIP) only when known.
 */
@Component
public class PurchaseOrderPdfRenderer {

    /** Data of the page, all text already formatted; never an HTTP body. */
    public record PurchaseOrderPdf(String number, String status, String buyerName, String buyerNip, String orderDate, String expectedDate, String supplierRef,
                                   String supplierName, String supplierNip, String supplierAddress, String warehouse,
                                   String note, List<PdfLine> lines, String totalNet, String totalVat,
                                   String totalGross) {
    }

    public record PdfLine(String name, String sku, String unit, int quantity, String netPrice, String vatRate,
                          String lineNet) {
    }

    private static final Color GRID = new Color(0xD0, 0xD4, 0xDA);
    private static final Color HEAD = new Color(0xF2, 0xF4, 0xF7);

    private final Font regular;
    private final Font bold;
    private final Font title;

    public PurchaseOrderPdfRenderer() {
        try {
            BaseFont base = BaseFont.createFont(BaseFont.HELVETICA, BaseFont.CP1250, BaseFont.NOT_EMBEDDED);
            BaseFont baseBold = BaseFont.createFont(BaseFont.HELVETICA_BOLD, BaseFont.CP1250, BaseFont.NOT_EMBEDDED);
            regular = new Font(base, 9);
            bold = new Font(baseBold, 9);
            title = new Font(baseBold, 15);
        } catch (Exception e) {
            throw new IllegalStateException("PDF fonts unavailable", e);
        }
    }

    public byte[] render(PurchaseOrderPdf d) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, 36, 36, 36, 36);
        try {
            PdfWriter.getInstance(doc, out);
            doc.addTitle("Zamówienie do dostawcy " + d.number());
            doc.addCreator("Nexlify inventory");
            doc.open();

            doc.add(new Paragraph("Zamówienie do dostawcy", title));
            doc.add(new Paragraph("Nr " + d.number(), bold));
            if (PurchaseOrder.CANCELLED.equals(d.status())) {
                doc.add(new Paragraph("ANULOWANE", bold));
            }
            doc.add(new Paragraph(" "));

            PdfPTable head = new PdfPTable(d.buyerName() == null ? 2 : 3);
            head.setWidthPercentage(100);
            if (d.buyerName() != null) {
                head.addCell(box("Zamawiający", join(d.buyerName(), d.buyerNip() == null ? null : "NIP: " + d.buyerNip())));
            }
            head.addCell(box("Dostawca", join(d.supplierName(), d.supplierNip() == null ? null : "NIP: " + d.supplierNip(),
                    d.supplierAddress())));
            head.addCell(box("Zamówienie", join("Data zamówienia: " + d.orderDate(),
                    d.expectedDate() == null ? null : "Oczekiwana dostawa: " + d.expectedDate(),
                    d.supplierRef() == null ? null : "Numer u dostawcy: " + d.supplierRef(),
                    d.warehouse() == null ? null : "Dostawa do: " + d.warehouse())));
            doc.add(head);
            doc.add(new Paragraph(" "));

            PdfPTable table = new PdfPTable(new float[] {0.5f, 3.6f, 1.0f, 1.0f, 1.3f, 0.8f, 1.4f});
            table.setWidthPercentage(100);
            table.setHeaderRows(1);
            for (String h : List.of("Lp.", "Nazwa towaru", "J.m.", "Ilość", "Cena netto", "VAT", "Wartość netto")) {
                table.addCell(head(h));
            }
            int lp = 1;
            for (PdfLine l : d.lines()) {
                table.addCell(cell(String.valueOf(lp++), Element.ALIGN_RIGHT));
                table.addCell(cell(l.sku() == null ? l.name() : l.name() + "\n" + l.sku(), Element.ALIGN_LEFT));
                table.addCell(cell(l.unit(), Element.ALIGN_LEFT));
                table.addCell(cell(String.valueOf(l.quantity()), Element.ALIGN_RIGHT));
                table.addCell(cell(l.netPrice(), Element.ALIGN_RIGHT));
                table.addCell(cell(l.vatRate() == null ? "" : l.vatRate() + "%", Element.ALIGN_RIGHT));
                table.addCell(cell(l.lineNet(), Element.ALIGN_RIGHT));
            }
            doc.add(table);

            doc.add(new Paragraph(" "));
            for (String totalLine : List.of("Razem netto: " + d.totalNet() + " PLN", "VAT: " + d.totalVat() + " PLN",
                    "Razem brutto: " + d.totalGross() + " PLN")) {
                Paragraph p = new Paragraph(totalLine, bold);
                p.setAlignment(Element.ALIGN_RIGHT);
                doc.add(p);
            }
            if (d.note() != null && !d.note().isBlank()) {
                doc.add(new Paragraph(" "));
                doc.add(new Paragraph("Uwagi", bold));
                doc.add(new Paragraph(d.note(), regular));
            }
        } catch (DocumentException e) {
            throw new IllegalStateException("PDF rendering failed", e);
        } finally {
            doc.close();
        }
        return out.toByteArray();
    }

    private static String join(String... parts) {
        List<String> out = new ArrayList<>();
        for (String p : parts) {
            if (p != null && !p.isBlank()) {
                out.add(p);
            }
        }
        return String.join("\n", out);
    }

    private PdfPCell box(String label, String body) {
        PdfPCell c = new PdfPCell();
        c.setBorderColor(GRID);
        c.setPadding(6);
        c.addElement(new Paragraph(label, bold));
        c.addElement(new Paragraph(body, regular));
        return c;
    }

    private PdfPCell head(String text) {
        PdfPCell c = new PdfPCell(new Phrase(text, bold));
        c.setBackgroundColor(HEAD);
        c.setBorderColor(GRID);
        c.setPadding(4);
        return c;
    }

    private PdfPCell cell(String text, int align) {
        PdfPCell c = new PdfPCell(new Phrase(text == null ? "" : text, regular));
        c.setHorizontalAlignment(align);
        c.setBorderColor(GRID);
        c.setPadding(4);
        return c;
    }
}
