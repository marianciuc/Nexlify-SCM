package com.marianciuc.nexifly.inventory.label;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.lowagie.text.Document;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.Barcode;
import com.lowagie.text.pdf.Barcode128;
import com.lowagie.text.pdf.BarcodeEAN;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfTemplate;
import com.lowagie.text.pdf.PdfWriter;

/**
 * Barcode labels as PDF (OpenPDF, Helvetica Cp1250 like {@code StockDocumentPdfRenderer}): A4 sheet of 3 x 7 cells of
 * 70 x 42.3 mm, or one 60 x 40 mm page per label. Text never leaves its cell: a line that does not fit is cut with
 * an ellipsis, so the number of labels and pages depends on the request only.
 */
@Component
public class LabelPdfRenderer {

    public enum Format {
        A4_3X7(3, 7, mm(70), mm(42.3f)), SINGLE_60X40(1, 1, mm(60), mm(40));

        final int columns;
        final int rows;
        final float cellWidth;
        final float cellHeight;

        Format(int columns, int rows, float cellWidth, float cellHeight) {
            this.columns = columns;
            this.rows = rows;
            this.cellWidth = cellWidth;
            this.cellHeight = cellHeight;
        }

        int perPage() {
            return columns * rows;
        }
    }

    /** One label: a bold title, up to three plain lines and a barcode ({@code ean} = EAN-13, else Code 128). */
    public record Label(String title, List<String> lines, String barcode, boolean ean) {
    }

    private static final float PADDING = 6f;
    private static final float TITLE_SIZE = 10f;
    private static final float LINE_SIZE = 8f;
    private static final float CAPTION_SIZE = 7f;
    private static final float BAR_HEIGHT = 24f;
    private static final Color GUIDE = new Color(0xB0, 0xB4, 0xBA);

    private final BaseFont regular;
    private final BaseFont bold;

    public LabelPdfRenderer() {
        try {
            regular = BaseFont.createFont(BaseFont.HELVETICA, BaseFont.CP1250, BaseFont.NOT_EMBEDDED);
            bold = BaseFont.createFont(BaseFont.HELVETICA_BOLD, BaseFont.CP1250, BaseFont.NOT_EMBEDDED);
        } catch (Exception e) {
            throw new IllegalStateException("PDF fonts unavailable", e);
        }
    }

    public static Label product(String name, String sku, String unit, String gtin) {
        String ean = BarcodeText.ean13(gtin);
        boolean useEan = !ean.isEmpty();
        String payload = useEan ? ean : BarcodeText.code128(gtin == null || gtin.isBlank() ? sku : gtin.trim());
        return new Label(name, List.of("SKU: " + nz(sku), "Jedn.: " + nz(unit)), payload, useEan);
    }

    public static Label location(String code, String warehouse, String zone) {
        return new Label(code, List.of("Magazyn: " + nz(warehouse), "Strefa: " + nz(zone)),
                BarcodeText.code128(code), false);
    }

    public static Label batch(String batchNo, String productName, String warehouse, String expiresAt, String location) {
        List<String> lines = new ArrayList<>();
        lines.add(nz(productName));
        lines.add("Magazyn: " + nz(warehouse) + (location == null || location.isBlank() ? "" : "  Lok.: " + location));
        lines.add("Ważne do: " + (expiresAt == null || expiresAt.isBlank() ? "-" : expiresAt));
        return new Label("Partia " + nz(batchNo), lines, BarcodeText.code128(batchNo), false);
    }

    public byte[] render(Format format, List<Label> labels) {
        if (labels.isEmpty()) {
            throw new IllegalArgumentException("no labels");
        }
        boolean sheet = format == Format.A4_3X7;
        Rectangle page = sheet ? new Rectangle(mm(210), mm(297)) : new Rectangle(format.cellWidth, format.cellHeight);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(page, 0, 0, 0, 0);
        try {
            PdfWriter writer = PdfWriter.getInstance(doc, out);
            doc.addTitle("Etykiety");
            doc.addCreator("Nexlify inventory");
            doc.open();
            PdfContentByte cb = writer.getDirectContent();
            int perPage = format.perPage();
            for (int i = 0; i < labels.size(); i++) {
                if (i > 0 && i % perPage == 0) {
                    doc.newPage();
                }
                int slot = i % perPage;
                float x = (slot % format.columns) * format.cellWidth;
                float top = page.getHeight() - (slot / format.columns) * format.cellHeight;
                draw(cb, labels.get(i), x, top - format.cellHeight, format.cellWidth, format.cellHeight, sheet);
                writer.setPageEmpty(false);
            }
            doc.close();
        } catch (Exception e) {
            throw new IllegalStateException("Label PDF failed", e);
        }
        return out.toByteArray();
    }

    private void draw(PdfContentByte cb, Label label, float x, float y, float w, float h, boolean guide) {
        if (guide) {
            cb.saveState();
            cb.setColorStroke(GUIDE);
            cb.setLineWidth(0.4f);
            cb.rectangle(x + 0.5f, y + 0.5f, w - 1f, h - 1f);
            cb.stroke();
            cb.restoreState();
        }
        float inner = w - 2 * PADDING;
        float cursor = y + h - PADDING - TITLE_SIZE;
        text(cb, bold, TITLE_SIZE, fit(bold, TITLE_SIZE, label.title(), inner), x + PADDING, cursor);
        for (String line : label.lines()) {
            cursor -= LINE_SIZE + 2;
            text(cb, regular, LINE_SIZE, fit(regular, LINE_SIZE, line, inner), x + PADDING, cursor);
        }
        if (label.barcode() == null || label.barcode().isEmpty()) {
            return;
        }
        Barcode bc = label.ean() ? new BarcodeEAN() : new Barcode128();
        if (label.ean()) {
            bc.setCodeType(Barcode.EAN13);
        } else {
            bc.setCodeType(Barcode.CODE128);
        }
        bc.setCode(label.barcode());
        bc.setBarHeight(BAR_HEIGHT);
        bc.setSize(CAPTION_SIZE);
        bc.setBaseline(CAPTION_SIZE + 1);
        bc.setFont(regular);
        bc.setX(0.8f);
        PdfTemplate t = bc.createTemplateWithBarcode(cb, Color.BLACK, Color.BLACK);
        float bw = t.getWidth();
        float bh = t.getHeight();
        float scale = Math.min(1f, Math.min(inner / bw, Math.max(0f, cursor - y - PADDING) / bh));
        if (scale <= 0f) {
            return;
        }
        float bx = x + PADDING + (inner - bw * scale) / 2f;
        cb.addTemplate(t, scale, 0, 0, scale, bx, y + PADDING);
    }

    private static void text(PdfContentByte cb, BaseFont font, float size, String s, float x, float y) {
        cb.beginText();
        cb.setFontAndSize(font, size);
        cb.setTextMatrix(x, y);
        cb.showText(s);
        cb.endText();
    }

    /** The text cut so that it is at most {@code width} points wide, ending in "..." when cut. */
    static String fit(BaseFont font, float size, String raw, float width) {
        String s = raw == null ? "" : raw.replaceAll("[\\r\\n\\t]+", " ").trim();
        if (font.getWidthPoint(s, size) <= width) {
            return s;
        }
        String dots = "...";
        int end = s.length();
        while (end > 0 && font.getWidthPoint(s.substring(0, end).stripTrailing() + dots, size) > width) {
            end--;
        }
        return s.substring(0, end).stripTrailing() + dots;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static float mm(float v) {
        return v * 72f / 25.4f;
    }
}
