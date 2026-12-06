package com.marianciuc.nexifly.integration.opening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.marianciuc.nexifly.integration.importing.ImportParser.FileRejected;
import com.marianciuc.nexifly.integration.importing.ImportParser.ParsedFile;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

class XlsxReaderTest {

    private static final String HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>";
    private static final String NS = "xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"";

    /** Archive with the given parts; the workbook lists sheet1 first unless the map holds its own workbook. */
    private static byte[] zip(Map<String, String> parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, String> e : parts.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    private static Map<String, String> workbook(String sheet1, String shared) {
        Map<String, String> parts = new LinkedHashMap<>();
        parts.put("xl/workbook.xml", HEAD + "<workbook " + NS + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                + "<sheets><sheet name=\"A\" sheetId=\"1\" r:id=\"rId1\"/><sheet name=\"B\" sheetId=\"2\" r:id=\"rId2\"/></sheets></workbook>");
        parts.put("xl/_rels/workbook.xml.rels", HEAD + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"x\" Target=\"worksheets/sheet1.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"x\" Target=\"worksheets/sheet2.xml\"/></Relationships>");
        if (shared != null) {
            parts.put("xl/sharedStrings.xml", HEAD + "<sst " + NS + ">" + shared + "</sst>");
        }
        parts.put("xl/worksheets/sheet1.xml", HEAD + "<worksheet " + NS + "><sheetData>" + sheet1 + "</sheetData></worksheet>");
        parts.put("xl/worksheets/sheet2.xml", HEAD + "<worksheet " + NS + "><sheetData><row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>other</t></is></c></row></sheetData></worksheet>");
        return parts;
    }

    private static String inline(String ref, String text) {
        return "<c r=\"" + ref + "\" t=\"inlineStr\"><is><t>" + text + "</t></is></c>";
    }

    @Test
    void readsSharedAndInlineStrings() {
        String sheet = "<row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c></row>"
                + "<row r=\"2\"><c r=\"A2\" t=\"s\"><v>2</v></c>" + inline("B2", "Mleko") + "</row>";
        String shared = "<si><t>sku</t></si><si><t>name</t></si>"
                + "<si><r><t>SKU</t></r><r><t>-1</t></r><rPh><t>ignored</t></rPh></si>";

        ParsedFile file = XlsxReader.read(zip(workbook(sheet, shared)));

        assertThat(file.headers()).containsExactly("sku", "name");
        assertThat(file.rows()).hasSize(1);
        assertThat(file.rows().getFirst().rowNo()).isEqualTo(2);
        assertThat(file.rows().getFirst().values()).containsEntry("sku", "SKU-1").containsEntry("name", "Mleko");
    }

    @Test
    void numericCellComesAsPlainText() {
        String sheet = "<row r=\"1\">" + inline("A1", "gtin") + inline("B1", "qty") + inline("C1", "cost") + "</row>"
                + "<row r=\"2\"><c r=\"A2\"><v>5.901234123457E12</v></c><c r=\"B2\"><v>12.0</v></c>"
                + "<c r=\"C2\" t=\"n\"><v>12.5</v></c></row>"
                + "<row r=\"3\"><c r=\"A3\"><v>5901234123457</v></c><c r=\"B3\"><v>1200</v></c></row>";

        ParsedFile file = XlsxReader.read(zip(workbook(sheet, null)));

        assertThat(file.rows().get(0).values()).containsEntry("gtin", "5901234123457").containsEntry("qty", "12")
                .containsEntry("cost", "12.5");
        assertThat(file.rows().get(1).values()).containsEntry("gtin", "5901234123457").containsEntry("qty", "1200")
                .containsEntry("cost", "");
    }

    @Test
    void numbersAreRoundedTo15SignificantDigitsAndTextIsKept() {
        String sheet = "<row r=\"1\">" + inline("A1", "a") + inline("B1", "b") + inline("C1", "c") + "</row>"
                + "<row r=\"2\"><c r=\"A2\"><v>0.30000000000000004</v></c>" + inline("B2", "0590123412345")
                + "<c r=\"C2\"><v>59012341234570</v></c></row>";
        ParsedFile file = XlsxReader.read(zip(workbook(sheet, null)));
        assertThat(file.rows().getFirst().values()).containsEntry("a", "0.3").containsEntry("b", "0590123412345")
                .containsEntry("c", "59012341234570");
    }

    @Test
    void skipsFullyBlankRowsAndReadsFirstSheetOnly() {
        String sheet = "<row r=\"1\">" + inline("A1", "sku") + inline("C1", "name") + "</row>"
                + "<row r=\"2\"/><row r=\"3\"><c r=\"A3\" t=\"inlineStr\"><is><t> </t></is></c></row>"
                + "<row r=\"4\">" + inline("A4", "X") + inline("C4", "Y") + "</row>";

        ParsedFile file = XlsxReader.read(zip(workbook(sheet, null)));

        assertThat(file.headers()).containsExactly("sku", "", "name");
        assertThat(file.rows()).hasSize(1);
        assertThat(file.rows().getFirst().rowNo()).isEqualTo(4);
        assertThat(file.rows().getFirst().values()).containsEntry("sku", "X").containsEntry("name", "Y");
    }

    @Test
    void readsBooleanAndErrorAndFormulaStringCells() {
        String sheet = "<row r=\"1\">" + inline("A1", "a") + inline("B1", "b") + inline("C1", "c") + "</row>"
                + "<row r=\"2\"><c r=\"A2\" t=\"b\"><v>1</v></c><c r=\"B2\" t=\"str\"><f>1+1</f><v>two</v></c>"
                + "<c r=\"C2\" t=\"b\"><v>0</v></c></row>";
        ParsedFile file = XlsxReader.read(zip(workbook(sheet, null)));
        assertThat(file.rows().getFirst().values()).containsEntry("a", "TRUE").containsEntry("b", "two")
                .containsEntry("c", "FALSE");
    }

    @Test
    void rejectsDoctypeAndExternalEntity() {
        Map<String, String> parts = workbook("<row r=\"1\">" + inline("A1", "sku") + "</row>", null);
        parts.put("xl/worksheets/sheet1.xml", HEAD + "<!DOCTYPE worksheet [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]>"
                + "<worksheet " + NS + "><sheetData><row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>&xxe;</t></is></c></row>"
                + "</sheetData></worksheet>");
        assertThatThrownBy(() -> XlsxReader.read(zip(parts))).isInstanceOf(FileRejected.class);

        Map<String, String> shared = workbook("<row r=\"1\">" + inline("A1", "sku") + "</row>", "<si><t>a</t></si>");
        shared.put("xl/sharedStrings.xml", HEAD + "<!DOCTYPE sst [<!ENTITY a \"b\">]><sst " + NS + "><si><t>&a;</t></si></sst>");
        assertThatThrownBy(() -> XlsxReader.read(zip(shared))).isInstanceOf(FileRejected.class);
    }

    @Test
    void rejectsMoreThan5000Rows() {
        StringBuilder sheet = new StringBuilder("<row r=\"1\">" + inline("A1", "sku") + "</row>");
        for (int i = 2; i <= 5002; i++) {
            sheet.append("<row r=\"").append(i).append("\">").append(inline("A" + i, "S" + i)).append("</row>");
        }
        assertThatThrownBy(() -> XlsxReader.read(zip(workbook(sheet.toString(), null))))
                .isInstanceOf(FileRejected.class).hasMessageContaining("5000");

        StringBuilder exact = new StringBuilder("<row r=\"1\">" + inline("A1", "sku") + "</row>");
        for (int i = 2; i <= 5001; i++) {
            exact.append("<row r=\"").append(i).append("\">").append(inline("A" + i, "S" + i)).append("</row>");
        }
        assertThat(XlsxReader.read(zip(workbook(exact.toString(), null))).rows()).hasSize(5000);
    }

    @Test
    void rejectsInflatedOver50MiB() {
        // a comment of 51 MiB deflates to a few dozen KiB: the archive is small, the inflated size is not
        Map<String, String> parts = workbook("<row r=\"1\">" + inline("A1", "sku") + "</row>", null);
        parts.put("xl/worksheets/sheet1.xml", HEAD + "<worksheet " + NS + "><!--" + "a".repeat(51 * 1024 * 1024)
                + "--><sheetData/></worksheet>");
        byte[] bomb = zip(parts);
        assertThat(bomb.length).isLessThan((int) XlsxReader.MAX_COMPRESSED_BYTES);
        assertThatThrownBy(() -> XlsxReader.read(bomb)).isInstanceOf(FileRejected.class)
                .hasMessageContaining("rozpakowaniu");
    }

    @Test
    void rejectsTooManyEntriesAndOversizedArchive() {
        Map<String, String> parts = workbook("<row r=\"1\">" + inline("A1", "sku") + "</row>", null);
        for (int i = 0; i < XlsxReader.MAX_ENTRIES + 1; i++) {
            parts.put("docProps/f" + i + ".xml", "<a/>");
        }
        assertThatThrownBy(() -> XlsxReader.read(zip(parts))).isInstanceOf(FileRejected.class)
                .hasMessageContaining("elementów");
        assertThatThrownBy(() -> XlsxReader.read(new byte[(int) XlsxReader.MAX_COMPRESSED_BYTES + 1]))
                .isInstanceOf(FileRejected.class);
    }

    @Test
    void notAZipIsFileRejected() {
        assertThatThrownBy(() -> XlsxReader.read("sku;name\n1;2".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(FileRejected.class);
        assertThatThrownBy(() -> XlsxReader.read(new byte[0])).isInstanceOf(FileRejected.class);
        assertThatThrownBy(() -> XlsxReader.read(null)).isInstanceOf(FileRejected.class);
        // a zip without any worksheet, one with broken XML, one with a sheet but no header
        assertThatThrownBy(() -> XlsxReader.read(zip(Map.of("readme.txt", "x")))).isInstanceOf(FileRejected.class);
        Map<String, String> broken = workbook("<row r=\"1\"><c", null);
        assertThatThrownBy(() -> XlsxReader.read(zip(broken))).isInstanceOf(FileRejected.class);
        assertThatThrownBy(() -> XlsxReader.read(zip(workbook("", null)))).isInstanceOf(FileRejected.class)
                .hasMessageContaining("nagłówka");
    }

    @Test
    void worksWithoutAWorkbookPartAndWithColumnsBeyondZ() {
        Map<String, String> parts = new LinkedHashMap<>();
        parts.put("xl/worksheets/sheet1.xml", HEAD + "<worksheet " + NS + "><sheetData><row r=\"1\">"
                + inline("A1", "sku") + inline("AB1", "far") + "</row><row r=\"2\">" + inline("A2", "1")
                + inline("AB2", "2") + "</row></sheetData></worksheet>");
        ParsedFile file = XlsxReader.read(zip(parts));
        assertThat(file.headers()).hasSize(28).startsWith("sku").endsWith("far");
        assertThat(file.rows().getFirst().values()).containsEntry("far", "2");
    }

    @Test
    void templateRoundTrips() {
        ParsedFile file = XlsxReader.read(OpeningStockTemplate.xlsx());
        assertThat(file.headers()).isEqualTo(OpeningStockTemplate.COLUMNS);
        assertThat(file.rows()).hasSize(1);
        assertThat(List.copyOf(file.rows().getFirst().values().values())).isEqualTo(OpeningStockTemplate.EXAMPLE);
    }

    private static String columnName(int index) {
        StringBuilder n = new StringBuilder();
        for (int i = index + 1; i > 0; i = (i - 1) / 26) {
            n.insert(0, (char) ('A' + (i - 1) % 26));
        }
        return n.toString();
    }

    @Test
    void sharedStringAmplificationIsRejectedQuickly() {
        // one 1000-character shared string (under the cell cap) referenced by 90 x 200 cells: ~18 M characters
        StringBuilder sheet = new StringBuilder("<row r=\"1\"><c r=\"A1\" t=\"s\"><v>1</v></c><c r=\"B1\" t=\"s\"><v>2</v></c></row>");
        for (int row = 2; row < 92; row++) {
            sheet.append("<row r=\"").append(row).append("\">");
            for (int col = 0; col < 200; col++) {
                sheet.append("<c r=\"").append(columnName(col)).append(row).append("\" t=\"s\"><v>0</v></c>");
            }
            sheet.append("</row>");
        }
        String shared = "<si><t>" + "x".repeat(1000) + "</t></si><si><t>sku</t></si><si><t>name</t></si>";
        byte[] file = zip(workbook(sheet.toString(), shared));
        assertThat(file.length).as("the archive itself is small").isLessThan(512 * 1024);

        long start = System.nanoTime();
        assertThatThrownBy(() -> XlsxReader.read(file)).isInstanceOf(FileRejected.class)
                .hasMessageContaining("MB tekstu");
        assertThat((System.nanoTime() - start) / 1_000_000).as("rejected without reading the whole amplified sheet")
                .isLessThan(5_000);
    }

    @Test
    void cellOverTheCharacterCapIsRejectedAndOneAtTheCapPasses() {
        String head = "<si><t>sku</t></si><si><t>name</t></si>";
        String sheet = "<row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c></row>"
                + "<row r=\"2\"><c r=\"A2\" t=\"s\"><v>2</v></c>" + inline("B2", "ok") + "</row>";
        ParsedFile ok = XlsxReader.read(zip(workbook(sheet, head + "<si><t>" + "a".repeat(1024) + "</t></si>")));
        assertThat(ok.rows().getFirst().values().get("sku")).hasSize(1024);
        assertThatThrownBy(() -> XlsxReader.read(zip(workbook(sheet, head + "<si><t>" + "a".repeat(1025) + "</t></si>"))))
                .isInstanceOf(FileRejected.class).hasMessageContaining("1024");
    }
}
