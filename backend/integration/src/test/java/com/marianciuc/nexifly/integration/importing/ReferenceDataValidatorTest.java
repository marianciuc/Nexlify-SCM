package com.marianciuc.nexifly.integration.importing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.marianciuc.nexifly.integration.importing.ImportDtos.IssueValue;
import com.marianciuc.nexifly.integration.importing.ImportParser.ParsedFile;
import com.marianciuc.nexifly.integration.importing.RowValidator.ValidatedRow;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

/** T-INT-01 for the reference-data entities of note 24 §5.3: PRICE and LOCATION (aliases, normalization, rules). */
class ReferenceDataValidatorTest {

    private final ImportParser parser = new ImportParser(JsonMapper.builder().build());

    private ParsedFile csv(String text) {
        return parser.parse("plik.csv", text, null);
    }

    @Nested
    class Prices {

        // Optima "Cennik" export: Polish headers with spaces and diacritics
        private static final String FILE = """
                Indeks;Nazwa;Cena netto;Waluta;MOQ
                ON-4471;Folia stretch;17,20;PLN;40
                ON-4519;Taśma;1 234,5;zł;
                on-4471;Duplikat;18,00;PLN;40
                ;Bez indeksu;1,00;PLN;1
                ON-4611;Karton;-2,35;PLN;1
                ON-4700;Paleta;12,00;EUR;1
                ON-4800;Worek;3,10;PLN;0
                """;

        @Test
        void mapsPolishAliasesAndValidatesEveryRow() {
            List<ValidatedRow> rows = RowValidator.validate("PRICE", csv(FILE), null);

            assertThat(rows.get(0).valid()).isTrue();
            assertThat(rows.get(0).normalized()).containsExactly(
                    java.util.Map.entry("externalSku", "ON-4471"), java.util.Map.entry("netPrice", "17.20"),
                    java.util.Map.entry("moq", "40"));
            assertThat(rows.get(1).normalized()).containsEntry("netPrice", "1234.50").doesNotContainKey("moq");
            assertThat(rows.get(2).error().code()).isEqualTo(IssueCatalog.DUPLICATE_SKU);
            assertThat(rows.get(2).error().message()).isEqualTo("SKU powtórzone w wierszu 2");
            assertThat(rows.get(3).error().code()).isEqualTo(IssueCatalog.MISSING_SKU);
            assertThat(rows.get(4).error().code()).isEqualTo(IssueCatalog.PRICE_FORMAT);
            assertThat(rows.get(4).error().column()).isEqualTo("Cena netto");
            assertThat(rows.get(5).error().code()).isEqualTo(IssueCatalog.CURRENCY_UNSUPPORTED);
            assertThat(rows.get(5).error().column()).isEqualTo("Waluta");
            assertThat(rows.get(6).error().code()).isEqualTo(IssueCatalog.MOQ_FORMAT);
        }

        @Test
        void fileWithoutSkuOrPriceColumnIsRejected() {
            assertThatThrownBy(() -> RowValidator.validate("PRICE", csv("nazwa;cena\nA;1\n"), null))
                    .isInstanceOf(ImportParser.FileRejected.class).hasMessageContaining("SKU");
            assertThatThrownBy(() -> RowValidator.validate("PRICE", csv("sku;nazwa\nA;x\n"), null))
                    .isInstanceOf(ImportParser.FileRejected.class).hasMessageContaining("ceny");
        }
    }

    @Nested
    class Locations {

        // enova "Adresy dostaw" export
        private static final String FILE = """
                Kod adresu;Nazwa;Ulica;Kod pocztowy;Miejscowość;Szerokość;Długość;Telefon;Okno dostaw;Winda
                5901234000109;Magazyn Centralny;ul. Prosta 1;00950;Warszawa;52,2297;21,0122;+48 22 111 22 33;8:00-16:00;tak
                MAG-KRK;Oddział Kraków;ul. Długa 5;31-147;Kraków;50.0647;19.9450;;;
                mag-krk;Duplikat;ul. Długa 5;31-147;Kraków;50.0647;19.9450;;;
                ;Bez kodu;ul. X;00-001;Warszawa;52;21;;;
                MAG-GDA;Gdańsk;;80-001;Gdańsk;54.35;18.65;;;
                MAG-POZ;Poznań;ul. Y 1;6O-001;Poznań;52.4;16.9;;;
                MAG-LDZ;Łódź;ul. Z 2;90-001;Łódź;;19.45;;;
                MAG-WRO;Wrocław;ul. W 3;50-001;Wrocław;151.1;17.03;;;
                MAG-SZC;Szczecin;ul. S 4;70-001;Szczecin;53.43;14.55;;24:00-26:00;
                MAG-LUB;Lublin;ul. L 5;20-001;Lublin;51.25;22.57;;;może
                """;

        @Test
        void mapsPolishAliasesAndValidatesEveryRow() {
            List<ValidatedRow> rows = RowValidator.validate("LOCATION", csv(FILE), null);

            assertThat(rows.get(0).valid()).isTrue();
            assertThat(rows.get(0).sku()).isEqualTo("5901234000109");
            assertThat(rows.get(0).normalized())
                    .containsEntry("externalCode", "5901234000109")
                    .containsEntry("name", "Magazyn Centralny")
                    .containsEntry("street", "ul. Prosta 1")
                    .containsEntry("postalCode", "00-950")
                    .containsEntry("city", "Warszawa")
                    .containsEntry("lat", "52.2297")
                    .containsEntry("lng", "21.0122")
                    .containsEntry("contact", "+48 22 111 22 33")
                    .containsEntry("window", "08:00-16:00")
                    .containsEntry("liftRequired", "true");
            assertThat(rows.get(1).normalized()).containsEntry("liftRequired", "false").doesNotContainKey("window");
            assertThat(rows).extracting(r -> r.valid() ? "OK" : r.error().code()).containsExactly(
                    "OK", "OK",
                    IssueCatalog.LOCATION_DUPLICATE,
                    IssueCatalog.LOCATION_CODE_MISSING,
                    IssueCatalog.ADDRESS_INCOMPLETE,
                    IssueCatalog.POSTAL_CODE_INVALID,
                    IssueCatalog.GEO_MISSING,
                    IssueCatalog.GEO_INVALID,
                    IssueCatalog.WINDOW_FORMAT,
                    IssueCatalog.FLAG_FORMAT);
            assertThat(rows.get(4).error().column()).isEqualTo("Ulica");
            assertThat(rows.get(6).error().column()).isEqualTo("Szerokość");
            assertThat(rows.get(6).error().message()).isEqualTo("Brak współrzędnych lokalizacji");
        }

        @Test
        void missingGeoColumnsFailEveryRowWithGeoMissing() {
            List<ValidatedRow> rows = RowValidator.validate("LOCATION",
                    csv("kod;nazwa;ulica;kod_pocztowy;miasto\nA;Magazyn;ul. A 1;00-001;Warszawa\n"), null);
            assertThat(rows.getFirst().error().code()).isEqualTo(IssueCatalog.GEO_MISSING);
            assertThat(rows.getFirst().error().column()).isEqualTo("szerokosc");
        }

        @Test
        void missingAddressColumnIsReportedByItsPolishName() {
            List<ValidatedRow> rows = RowValidator.validate("LOCATION",
                    csv("kod;ulica;kod_pocztowy;miasto\nA;ul. A 1;00-001;Warszawa\n"), null);
            assertThat(rows.getFirst().error().code()).isEqualTo(IssueCatalog.ADDRESS_INCOMPLETE);
            assertThat(rows.getFirst().error().column()).isEqualTo("nazwa");
        }

        @Test
        void fileWithoutCodeColumnIsRejected() {
            assertThatThrownBy(() -> RowValidator.validate("LOCATION", csv("nazwa;miasto\nA;B\n"), null))
                    .isInstanceOf(ImportParser.FileRejected.class).hasMessageContaining("kodu adresu");
        }
    }

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({"Kod pocztowy,kodpocztowy", "kod_pocztowy,kodpocztowy", "Miejscowość,miejscowosc",
            "Długość,dlugosc", "  Cena NETTO ,cenanetto"})
    void headerNormalization(String raw, String expected) {
        assertThat(ReferenceDataValidator.normalize(raw)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({"tak,true", "TAK,true", "1,true", "x,true", "nie,false", "0,false", "N,false", "może,"})
    void flags(String raw, Boolean expected) {
        assertThat(ReferenceDataValidator.flag(raw)).isEqualTo(expected);
    }

    @Test
    void domainErrorColumnFollowsTheFieldOfTheCode() {
        List<IssueValue> price = List.of(new IssueValue("Indeks", "A"), new IssueValue("Cena netto", "1"),
                new IssueValue("MOQ", "1"));
        assertThat(ReferenceDataValidator.columnFor("MARGIN_BELOW_MIN", price)).isEqualTo("Cena netto");
        assertThat(ReferenceDataValidator.columnFor("MOQ_STEP", price)).isEqualTo("MOQ");
        assertThat(ReferenceDataValidator.columnFor("PRICE_OFFER_UNKNOWN", price)).isEqualTo("Indeks");
        assertThat(ReferenceDataValidator.columnFor(null, price)).isEqualTo("Indeks");
        List<IssueValue> location = List.of(new IssueValue("Nazwa", "A"), new IssueValue("Kod adresu", "K"),
                new IssueValue("Kod pocztowy", "00-001"), new IssueValue("lat", "1"));
        assertThat(ReferenceDataValidator.columnFor("POSTAL_CODE_INVALID", location)).isEqualTo("Kod pocztowy");
        assertThat(ReferenceDataValidator.columnFor("GEO_MISSING", location)).isEqualTo("lat");
        assertThat(ReferenceDataValidator.columnFor("HTTP_405", location)).isEqualTo("Kod adresu");
        assertThat(ReferenceDataValidator.columnFor("X", List.of(new IssueValue("foo", "1")))).isEqualTo("foo");
        assertThat(ReferenceDataValidator.columnFor("X", List.of())).isEmpty();
    }

    @Test
    void contractPriceRowsAreKeyedByContractorAndCarryValidity() {
        String file = """
                Indeks;Kontrahent;Cena netto;od;do;ilosc_min;MOQ
                ON-4471;PL 526-025-09-95;16,10;01.12.2026;31.12.2026;10;5
                ON-4471;;17,20;;;;40
                ON-4471;5260250995;15,90;2027-01-01;;;
                ON-4471;5260250995;15,90;2027-01-01;;;
                ON-4519;5260250994;1,00;;;;
                ON-4519;ODB-77;1,00;31.02.2026;;;
                ON-4519;ODB-77;1,00;01.12.2026;30.11.2026;;
                ON-4519;ODB-77;1,00;;;0;
                """;
        List<ValidatedRow> rows = RowValidator.validate("PRICE", csv(file), null);

        assertThat(rows.get(0).sku()).isEqualTo("ON-4471@5260250995");
        assertThat(rows.get(0).normalized()).containsEntry("contractor", "5260250995")
                .containsEntry("netPrice", "16.10").containsEntry("validFrom", "2026-12-01")
                .containsEntry("validTo", "2026-12-31").containsEntry("minQty", "10").doesNotContainKey("moq");
        assertThat(rows.get(1).sku()).isEqualTo("ON-4471");
        assertThat(rows.get(1).normalized()).containsEntry("moq", "40").doesNotContainKey("contractor");
        assertThat(rows.get(2).valid()).isTrue();
        assertThat(rows).extracting(r -> r.valid() ? "OK" : r.error().code()).containsExactly("OK", "OK", "OK",
                IssueCatalog.DUPLICATE_SKU, IssueCatalog.CONTRACTOR_INVALID, IssueCatalog.DATE_FORMAT,
                IssueCatalog.DATE_RANGE, IssueCatalog.MOQ_FORMAT);
        assertThat(rows.get(4).error().column()).isEqualTo("Kontrahent");
        assertThat(rows.get(6).error().column()).isEqualTo("do");
    }

    @Test
    void contractorErrorsPointAtTheContractorColumn() {
        List<IssueValue> v = List.of(new IssueValue("Indeks", "A"), new IssueValue("Kontrahent", "1"),
                new IssueValue("od", "x"));
        assertThat(ReferenceDataValidator.columnFor("CONTRACTOR_UNKNOWN", v)).isEqualTo("Kontrahent");
        assertThat(ReferenceDataValidator.columnFor("ORDER_SELF_PURCHASE", v)).isEqualTo("Kontrahent");
        assertThat(ReferenceDataValidator.columnFor("PRICE_AGREEMENT_OVERLAP", v)).isEqualTo("od");
        assertThat(ReferenceDataValidator.isValidNip("5260250995")).isTrue();
        assertThat(ReferenceDataValidator.isValidNip("526025099")).isFalse();
    }
}
