package com.marianciuc.nexifly.integration.importing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.marianciuc.nexifly.integration.importing.ImportParser.ParsedFile;
import com.marianciuc.nexifly.integration.importing.RowValidator.ValidatedRow;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

/** T-INT-01: parsing, mapping, transformations and row validation. */
class ImportParsingTest {

    private final ImportParser parser = new ImportParser(JsonMapper.builder().build());

    private static final String CSV = """
            sku;nazwa;ean;cena_netto;moq;magazyn
            ON-4471;Folia stretch 23 µm 500 mm;5901234123457;17,20;40;WAW1
            ON-4519;Taśma pakowa 48 mm;;17.2O;36;WAW1
            ON-4611;Karton klapowy;5901234123458;2,35;45;waw1
            ON-4471;Duplikat;5901234123457;1 234,50;10;WAW1
            ;Bez SKU;;1,00;1;WAW1
            ON-5000;Zły kod;5901234123457;3,00;0;WAW1
            """;

    @Test
    void parsesSemicolonCsvWithHeaderAndLineNumbers() {
        ParsedFile file = parser.parse("oferty.csv", CSV, null);
        assertThat(file.headers()).containsExactly("sku", "nazwa", "ean", "cena_netto", "moq", "magazyn");
        assertThat(file.rows()).hasSize(6);
        assertThat(file.rows().getFirst().rowNo()).isEqualTo(2);
        assertThat(file.rows().getFirst().values()).containsEntry("cena_netto", "17,20");
    }

    @Test
    void validatesRowsAgainstTheDefaultMapping() {
        List<ValidatedRow> rows = RowValidator.validate("OFFERS", parser.parse("oferty.csv", CSV, null), null);

        assertThat(rows.get(0).valid()).isTrue();
        assertThat(rows.get(0).normalized()).containsEntry("externalSku", "ON-4471").containsEntry("netPrice", "17.20")
                .containsEntry("gtin", "5901234123457").containsEntry("moq", "40").containsEntry("warehouseCode", "WAW1");
        assertThat(rows.get(1).error().code()).isEqualTo(IssueCatalog.PRICE_FORMAT);
        assertThat(rows.get(1).error().column()).isEqualTo("cena_netto");
        assertThat(rows.get(2).error().code()).isEqualTo(IssueCatalog.GTIN_INVALID);
        assertThat(rows.get(3).error().code()).isEqualTo(IssueCatalog.DUPLICATE_SKU);
        assertThat(rows.get(3).error().message()).isEqualTo("SKU powtórzone w wierszu 2");
        assertThat(rows.get(4).error().code()).isEqualTo(IssueCatalog.MISSING_SKU);
        assertThat(rows.get(5).error().code()).isEqualTo(IssueCatalog.MOQ_FORMAT);
    }

    @Test
    void fileThatDoesNotMatchTheMappingIsRejected() {
        ParsedFile file = parser.parse("x.csv", "kod,cena\nA,1\n", null);
        assertThatThrownBy(() -> RowValidator.validate("OFFERS", file, null))
                .isInstanceOf(ImportParser.FileRejected.class)
                .hasMessageContaining("mapowania");
    }

    @Test
    void parsesJsonArrayAndRowsWrapper() {
        ParsedFile a = parser.parse("p.json", "[{\"nr\":\"PZ/1\",\"qty\":5},{\"nr\":\"PZ/2\",\"qty\":7}]", null);
        ParsedFile b = parser.parse("p.txt", "{\"rows\":[{\"nr\":\"PZ/1\"}]}", null);
        assertThat(a.rows()).hasSize(2);
        assertThat(a.rows().get(1).values()).containsEntry("qty", "7");
        assertThat(b.rows()).hasSize(1);
        List<ValidatedRow> generic = RowValidator.validate("RECEIPTS", a, null);
        assertThat(generic).allMatch(ValidatedRow::valid);
        assertThat(generic.getFirst().normalized()).containsEntry("externalId", "PZ/1");
    }

    @Test
    void brokenFilesAreRejected() {
        assertThatThrownBy(() -> parser.parse("a.json", "[1,2]", null)).isInstanceOf(ImportParser.FileRejected.class);
        assertThatThrownBy(() -> parser.parse("a.json", "{oops", null)).isInstanceOf(ImportParser.FileRejected.class);
        assertThatThrownBy(() -> parser.parse("a.csv", "   ", null)).isInstanceOf(ImportParser.FileRejected.class);
    }

    @Test
    void detectsDelimiter() {
        assertThat(ImportParser.resolveDelimiter("a;b;c\n", null)).isEqualTo(';');
        assertThat(ImportParser.resolveDelimiter("a,b,c\n", null)).isEqualTo(',');
        assertThat(ImportParser.resolveDelimiter("a\tb\tc\n", null)).isEqualTo('\t');
        assertThat(ImportParser.resolveDelimiter("a,b\n", ";")).isEqualTo(';');
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "17,20|17.20", "17,2|17.20", "1 234,50|1234.50", "1.234,50|1234.50", "17.20|17.20", "5|5.00",
            "17.2O|", "-3,00|", "0,00|", "abc|", "1,234|"})
    void plDecimal(String raw, String expected) {
        assertThat(RowValidator.parsePrice(raw)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({"5901234123457,true", "5901234123458,false", "96385074,true", "036000291452,true",
            "12345,false", "590123412345A,false"})
    void gtinCheckDigit(String gtin, boolean valid) {
        assertThat(RowValidator.isValidGtin(gtin)).isEqualTo(valid);
    }
}
