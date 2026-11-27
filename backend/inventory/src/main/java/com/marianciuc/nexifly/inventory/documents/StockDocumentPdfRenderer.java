package com.marianciuc.nexifly.inventory.documents;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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
 * PDF of a warehouse document PZ / PZK / WZ / MM / RW / PW / INW (vault note 34 §4 "PDF"; WZ goes to the driver with
 * the CMR, note 38 §5). Same library and font approach as billing's {@code InvoicePdfRenderer} (OpenPDF, Helvetica
 * Cp1250 — Polish diacritics without embedded fonts). Cost columns are rendered only when {@code showCost}
 * (T-WMS-08: the PDF must not leak what the JSON hides).
 */
@Component
public class StockDocumentPdfRenderer {

    /** Document data independent of the persistence model (a saga WZ has no stock_documents row). */
    public record PdfDocument(String number, String type, String status, String date, String warehouse,
                              String warehouseAddress, String targetWarehouse, String counterparty,
                              String supplierDocNo, String reason, String refDocNo, String orderNo, String createdBy,
                              String postedAt, String postedBy, List<PdfLine> lines, List<PdfCost> costs,
                              String value, boolean showCost) {
    }

    public record PdfLine(String name, String gtin, String batchNo, String expiresAt, int quantity, String unit,
                          String unitCost, String value) {
    }

    public record PdfCost(String kind, String note, String amount, String key) {
    }

    static final Map<String, String> TITLES = Map.of(
            "PZ", "PZ — Przyjęcie zewnętrzne",
            "PZK", "PZK — Korekta przyjęcia zewnętrznego",
            "WZ", "WZ — Wydanie zewnętrzne",
            "MM", "MM — Przesunięcie międzymagazynowe",
            "RW", "RW — Rozchód wewnętrzny",
            "PW", "PW — Przychód wewnętrzny",
            "INW", "INW — Inwentaryzacja");

    private static final Color GRID = new Color(0xD0, 0xD4, 0xDA);
    private static final Color HEAD = new Color(0xF2, 0xF4, 0xF7);

    private final Font regular;
    private final Font bold;
    private final Font small;
    private final Font title;

    public StockDocumentPdfRenderer() {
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

    public byte[] render(PdfDocument d) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, 36, 36, 36, 36);
        try {
            PdfWriter.getInstance(doc, out);
            String number = d.number() == null || d.number().isBlank() ? "(szkic)" : d.number();
            doc.addTitle(d.type() + " " + number);
            doc.addCreator("Nexlify inventory");
            doc.open();

            doc.add(new Paragraph(TITLES.getOrDefault(d.type(), d.type()) + " nr " + number, title));
            if (!"POSTED".equals(d.status())) {
                doc.add(new Paragraph("Status: " + status(d.status()) + " — dokument nie jest zaksięgowany", bold));
            }
            doc.add(spacer());

            PdfPTable head = new PdfPTable(2);
            head.setWidthPercentage(100);
            head.addCell(box("Magazyn", lines(d.warehouse(), d.warehouseAddress(),
                    d.targetWarehouse() == null ? null : "Magazyn docelowy: " + d.targetWarehouse())));
            head.addCell(box("Dokument", lines(
                    d.date() == null ? null : "Data: " + d.date(),
                    d.counterparty() == null ? null : "Kontrahent: " + d.counterparty(),
                    d.supplierDocNo() == null ? null : "Dokument dostawcy: " + d.supplierDocNo(),
                    d.orderNo() == null ? null : "Zamówienie: " + d.orderNo(),
                    d.refDocNo() == null ? null : "Dotyczy: " + d.refDocNo(),
                    d.reason() == null ? null : "Przyczyna: " + d.reason())));
            doc.add(head);
            doc.add(spacer());

            List<String> headers = new ArrayList<>(List.of("Lp.", "Nazwa towaru", "Partia", "Termin", "Ilość", "J.m."));
            List<Float> widths = new ArrayList<>(List.of(0.5f, 4.0f, 1.4f, 1.2f, 0.9f, 0.7f));
            if (d.showCost()) {
                headers.addAll(List.of("Koszt jedn.", "Wartość"));
                widths.addAll(List.of(1.2f, 1.3f));
            }
            float[] w = new float[widths.size()];
            for (int i = 0; i < w.length; i++) {
                w[i] = widths.get(i);
            }
            PdfPTable table = new PdfPTable(w);
            table.setWidthPercentage(100);
            table.setHeaderRows(1);
            headers.forEach(h -> table.addCell(head(h)));
            int lp = 1;
            for (PdfLine l : d.lines()) {
                table.addCell(cell(String.valueOf(lp++), Element.ALIGN_RIGHT));
                table.addCell(cell(l.gtin() == null ? l.name() : l.name() + "\nGTIN " + l.gtin(), Element.ALIGN_LEFT));
                table.addCell(cell(l.batchNo(), Element.ALIGN_LEFT));
                table.addCell(cell(l.expiresAt() == null ? "—" : l.expiresAt(), Element.ALIGN_LEFT));
                table.addCell(cell(String.valueOf(l.quantity()), Element.ALIGN_RIGHT));
                table.addCell(cell(l.unit(), Element.ALIGN_LEFT));
                if (d.showCost()) {
                    table.addCell(cell(l.unitCost(), Element.ALIGN_RIGHT));
                    table.addCell(cell(l.value(), Element.ALIGN_RIGHT));
                }
            }
            doc.add(table);

            if (d.showCost()) {
                if (!d.costs().isEmpty()) {
                    doc.add(spacer());
                    doc.add(new Paragraph("Koszty dodatkowe (landed cost)", bold));
                    PdfPTable costs = new PdfPTable(new float[]{1.6f, 3.4f, 1.6f, 1.4f});
                    costs.setWidthPercentage(100);
                    for (String h : List.of("Rodzaj", "Opis", "Klucz podziału", "Kwota netto")) {
                        costs.addCell(head(h));
                    }
                    for (PdfCost c : d.costs()) {
                        costs.addCell(cell(c.kind(), Element.ALIGN_LEFT));
                        costs.addCell(cell(c.note() == null ? "" : c.note(), Element.ALIGN_LEFT));
                        costs.addCell(cell(c.key() == null ? "" : c.key(), Element.ALIGN_LEFT));
                        costs.addCell(cell(c.amount(), Element.ALIGN_RIGHT));
                    }
                    doc.add(costs);
                }
                Paragraph total = new Paragraph("Wartość dokumentu netto: " + d.value() + " PLN", bold);
                total.setAlignment(Element.ALIGN_RIGHT);
                doc.add(spacer());
                doc.add(total);
            }

            doc.add(spacer());
            doc.add(spacer());
            PdfPTable signatures = new PdfPTable(3);
            signatures.setWidthPercentage(100);
            signatures.addCell(signature("Wystawił", d.createdBy()));
            signatures.addCell(signature("Zatwierdził", d.postedBy()));
            signatures.addCell(signature("WZ".equals(d.type()) ? "Odebrał (kierowca)" : "Przyjął", null));
            doc.add(signatures);
            if (d.postedAt() != null) {
                doc.add(new Paragraph("Zaksięgowano: " + d.postedAt(), small));
            }
        } catch (DocumentException e) {
            throw new IllegalStateException("PDF rendering failed", e);
        } finally {
            doc.close();
        }
        return out.toByteArray();
    }

    static String status(String status) {
        return switch (status == null ? "" : status) {
            case "DRAFT" -> "SZKIC";
            case "CANCELLED" -> "ANULOWANY (STORNO)";
            default -> status;
        };
    }

    private static String lines(String... parts) {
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

    private PdfPCell signature(String label, String who) {
        PdfPCell c = new PdfPCell();
        c.setBorderColor(GRID);
        c.setMinimumHeight(48);
        c.setPadding(6);
        c.addElement(new Paragraph(label, small));
        if (who != null && !who.isBlank()) {
            c.addElement(new Paragraph(who, regular));
        }
        return c;
    }

    private static Paragraph spacer() {
        return new Paragraph(" ");
    }
}
