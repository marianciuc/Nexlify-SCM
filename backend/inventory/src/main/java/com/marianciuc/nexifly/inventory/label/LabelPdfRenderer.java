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

    /**
     * One label: a bold title (up to two lines), plain lines (one line each, the first {@code wrapped} of them up to
     * two) and a barcode ({@code ean} = EAN-13, else Code 128).
     */
    public record Label(String title, List<String> lines, int wrapped, String barcode, boolean ean) {
    }

    private static final float PADDING = 6f;
    private static final float TITLE_SIZE = 10f;
    private static final float LINE_SIZE = 8f;
    private static final float CAPTION_SIZE = 7f;
    private static final float BAR_HEIGHT = 24f;
    /** Narrowest Code 128 bar; below this a scanner cannot read it, so the code is printed as text instead. */
    static final float MIN_MODULE = mm(0.25f);
    private static final float EAN_MODULE = 0.9f;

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
        return new Label(name, List.of("SKU: " + nz(sku), "Jedn.: " + nz(unit)), 0, payload, useEan);
    }

    public static Label location(String code, String warehouse, String zone) {
        return new Label(code, List.of("Magazyn: " + nz(warehouse), "Strefa: " + nz(zone)), 0,
                BarcodeText.code128(code), false);
    }

    public static Label batch(String batchNo, String productName, String warehouse, String expiresAt, String location) {
        List<String> lines = new ArrayList<>();
        lines.add(nz(productName));
        lines.add("Magazyn: " + nz(warehouse) + (location == null || location.isBlank() ? "" : "  Lok.: " + location));
        lines.add("Ważne do: " + (expiresAt == null || expiresAt.isBlank() ? "-" : expiresAt));
        return new Label("Partia " + nz(batchNo), lines, 1, BarcodeText.code128(batchNo), false);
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
                draw(cb, labels.get(i), format, x, top - format.cellHeight);
                writer.setPageEmpty(false);
            }
            doc.close();
        } catch (Exception e) {
            throw new IllegalStateException("Label PDF failed", e);
        }
        return out.toByteArray();
    }

    /** Module (narrowest bar, points) the label's Code 128 is drawn with in {@code format}; 0 = no bars (EAN: its fixed module). */
    float barcodeModule(Label label, Format format) {
        if (label.barcode() == null || label.barcode().isEmpty()) {
            return 0f;
        }
        if (label.ean()) {
            return EAN_MODULE;
        }
        Barcode128 bc = code128(label.barcode(), MIN_MODULE);
        return bc.getBarcodeSize().getWidth() <= format.cellWidth - 2 * PADDING ? MIN_MODULE : 0f;
    }

    private static Barcode128 code128(String code, float module) {
        Barcode128 bc = new Barcode128();
        bc.setCodeType(Barcode.CODE128);
        bc.setCode(code);
        bc.setBarHeight(BAR_HEIGHT);
        bc.setX(module);
        bc.setFont(null);
        bc.setSize(0);
        bc.setBaseline(0);
        return bc;
    }

    private void draw(PdfContentByte cb, Label label, Format format, float x, float y) {
        float w = format.cellWidth;
        float h = format.cellHeight;
        float inner = w - 2 * PADDING;
        float cursor = y + h - PADDING - TITLE_SIZE;
        for (String line : wrap(bold, TITLE_SIZE, label.title(), inner)) {
            text(cb, bold, TITLE_SIZE, line, x + PADDING, cursor);
            cursor -= TITLE_SIZE + 2;
        }
        cursor += 1;
        for (int i = 0; i < label.lines().size(); i++) {
            List<String> parts = i < label.wrapped() ? wrap(regular, LINE_SIZE, label.lines().get(i), inner)
                    : List.of(fit(regular, LINE_SIZE, label.lines().get(i), inner));
            for (String part : parts) {
                text(cb, regular, LINE_SIZE, part, x + PADDING, cursor);
                cursor -= LINE_SIZE + 2;
            }
        }
        String code = label.barcode();
        if (code == null || code.isEmpty()) {
            return;
        }
        float baseY = y + PADDING;
        if (label.ean()) {
            BarcodeEAN bc = new BarcodeEAN();
            bc.setCodeType(Barcode.EAN13);
            bc.setCode(code);
            bc.setBarHeight(BAR_HEIGHT);
            bc.setSize(CAPTION_SIZE);
            bc.setBaseline(CAPTION_SIZE + 1);
            bc.setFont(regular);
            bc.setX(EAN_MODULE);
            PdfTemplate t = bc.createTemplateWithBarcode(cb, Color.BLACK, Color.BLACK);
            cb.addTemplate(t, x + PADDING + Math.max(0f, (inner - t.getWidth()) / 2f), baseY);
        } else if (barcodeModule(label, format) > 0f) {
            Barcode128 bc = code128(code, MIN_MODULE);
            PdfTemplate t = bc.createTemplateWithBarcode(cb, Color.BLACK, null);
            cb.addTemplate(t, x + PADDING + (inner - t.getWidth()) / 2f, baseY + CAPTION_SIZE + 2);
            String cap = fit(regular, CAPTION_SIZE, code, inner);
            text(cb, regular, CAPTION_SIZE, cap, x + PADDING + (inner - regular.getWidthPoint(cap, CAPTION_SIZE)) / 2f,
                    baseY);
        } else {
            text(cb, regular, LINE_SIZE, fit(regular, LINE_SIZE, code, inner), x + PADDING, baseY);
        }
    }

    /** At most two lines at word boundaries (a word wider than the line is broken); the end of line two is cut with "...". */
    static List<String> wrap(BaseFont font, float size, String raw, float width) {
        String s = raw == null ? "" : raw.replaceAll("[\\r\\n\\t]+", " ").trim();
        if (font.getWidthPoint(s, size) <= width) {
            return List.of(s);
        }
        String first = "";
        int pos = 0;
        while (pos < s.length()) {
            int sp = s.indexOf(' ', pos);
            String candidate = sp < 0 ? s : s.substring(0, sp);
            if (font.getWidthPoint(candidate, size) > width) {
                break;
            }
            first = candidate;
            if (sp < 0) {
                break;
            }
            pos = sp + 1;
        }
        if (first.isEmpty()) {
            int end = s.length();
            while (end > 1 && font.getWidthPoint(s.substring(0, end), size) > width) {
                end--;
            }
            first = s.substring(0, end);
        }
        String rest = s.substring(first.length()).trim();
        if (rest.isEmpty()) {
            return List.of(first);
        }
        return List.of(first, fit(font, size, rest, width));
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
