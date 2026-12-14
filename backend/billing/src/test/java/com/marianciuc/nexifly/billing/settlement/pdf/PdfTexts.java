package com.marianciuc.nexifly.billing.settlement.pdf;

import java.nio.file.Files;
import java.nio.file.Path;

import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

/** Reads a PDF back: the text of every page with whitespace collapsed to single spaces; the page count. */
final class PdfTexts {

    private PdfTexts() {
    }

    static String text(byte[] pdf) throws Exception {
        PdfReader reader = new PdfReader(pdf);
        PdfTextExtractor extractor = new PdfTextExtractor(reader);
        StringBuilder all = new StringBuilder();
        for (int p = 1; p <= reader.getNumberOfPages(); p++) {
            all.append(extractor.getTextFromPage(p)).append('\n');
        }
        return repair(all.toString()).replaceAll("\\s+", " ").trim();
    }

    /**
     * OpenPDF's text extractor reads a few Cp1250 letters of the built-in Helvetica as Latin-1 (the codes in the file
     * are right, see DirectInvoicePdfRendererTest.polishLettersReachThePdfAsCp1250CodesWithTheRightGlyphNames): Ł as
     * the pound sign, ż as the inverted question mark, ń as ae. Mapped back here so that assertions can use the
     * real text.
     */
    static String repair(String text) {
        return text.replace('\u00A3', 'Ł').replace('\u00BF', 'ż').replace('\u00E6', 'ń');
    }

    /** The text without any whitespace, for comparing cells that the extractor glues together. */
    static String squash(String text) {
        return text.replaceAll("\\s+", "");
    }

    /** True when {@code part} is in {@code text}, ignoring all whitespace on both sides. */
    static boolean has(String text, String part) {
        return squash(text).contains(squash(part));
    }

    static int pages(byte[] pdf) throws Exception {
        return new PdfReader(pdf).getNumberOfPages();
    }

    /** Writes the PDF under {@code build/pdf-samples} when {@code -Dpdf.samples=true} (for a visual check). */
    static void sample(String name, byte[] pdf) throws Exception {
        if (Boolean.getBoolean("pdf.samples") || System.getenv("PDF_SAMPLES") != null) {
            Path dir = Path.of("build", "pdf-samples");
            Files.createDirectories(dir);
            Files.write(dir.resolve(name), pdf);
        }
    }
}
