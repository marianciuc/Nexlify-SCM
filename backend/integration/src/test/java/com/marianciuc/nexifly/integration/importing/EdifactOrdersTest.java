package com.marianciuc.nexifly.integration.importing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.marianciuc.nexifly.integration.importing.EdifactParser.Segment;
import com.marianciuc.nexifly.integration.importing.ImportDtos.IssueValue;
import com.marianciuc.nexifly.integration.importing.RowValidator.ValidatedRow;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** T-INT-07 (note 24 §5.4): EDIFACT ORDERS D96A reference files → normalized ORDERS import rows. */
class EdifactOrdersTest {

    static final String OFFER_A = "0b6c2a8e-0000-4000-8000-00000000000a";
    static final String OFFER_B = "0b6c2a8e-0000-4000-8000-00000000000b";
    static final String OFFER_C = "0b6c2a8e-0000-4000-8000-00000000000c";
    static final String LOCATION_DP = "1c7d3b9f-0000-4000-8000-000000000001";
    static final String SELLER = "2d8e4c0a-0000-4000-8000-000000000002";

    static final Map<String, String> REFS = Map.of(
            "GTIN|5901234123457", OFFER_A,
            "GTIN|5901234123464", OFFER_B,
            "GTIN|5901234123471", OFFER_C,
            "LOCATION|5901234000109", LOCATION_DP,
            "GLN|5909876000006", SELLER);
    static final EdifactOrders.References LOOKUP = (entity, id) -> Optional.ofNullable(REFS.get(entity + "|" + id));

    private final JsonMapper json = JsonMapper.builder().build();

    static String sample(String name) {
        try (InputStream in = EdifactOrdersTest.class.getResourceAsStream("/edifact/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<Map<String, String>> lines(ValidatedRow row) {
        return json.readValue(row.normalized().get("lines"), new TypeReference<>() {
        });
    }

    private static String value(ValidatedRow row, String column) {
        return row.values().stream().filter(v -> v.column().equals(column)).map(IssueValue::value).findFirst()
                .orElse(null);
    }

    @Nested
    class ReferenceFiles {

        @Test
        void twoMessageInterchangeBecomesTwoOrderDraftsForReview() {
            String content = sample("orders_d96a_valid.edi");
            assertThat(EdifactOrders.isEdifact(content)).isTrue();

            List<ValidatedRow> rows = EdifactOrders.validate(EdifactOrders.messages(content), LOOKUP, json);

            assertThat(rows).hasSize(2).allMatch(ValidatedRow::valid);
            ValidatedRow first = rows.getFirst();
            assertThat(first.rowNo()).isEqualTo(1);
            assertThat(first.sku()).isEqualTo("ZAM/2026/11/0457");
            assertThat(first.normalized())
                    .containsEntry("externalId", "ZAM/2026/11/0457")
                    .containsEntry("nr", "ZAM/2026/11/0457")
                    .containsEntry("requiresReview", "true")
                    .containsEntry("format", EdifactOrders.FORMAT)
                    .containsEntry("documentDate", "2026-11-27")
                    .containsEntry("requestedDeliveryDate", "2026-12-03")
                    .containsEntry("buyerGln", "5901234000000")
                    .containsEntry("sellerGln", "5909876000006")
                    .containsEntry("sellerCompanyId", SELLER)
                    .containsEntry("deliveryGln", "5901234000109")
                    .containsEntry("deliveryLocationId", LOCATION_DP)
                    .containsEntry("currency", "PLN");
            assertThat(lines(first)).containsExactly(
                    Map.of("lineNo", "1", "offerId", OFFER_A, "gtin", "5901234123457", "quantity", "48",
                            "expectedUnitNet", "17.20"),
                    Map.of("lineNo", "2", "offerId", OFFER_B, "gtin", "5901234123464", "quantity", "12",
                            "expectedUnitNet", "2.35"));
            // FTX (with released ':' and apostrophe), RFF and IMD are outside the subset → a warning, no error
            assertThat(value(first, "ostrzeżenie")).isEqualTo("Pominięto nieobsługiwane segmenty: FTX, RFF, IMD");
            assertThat(value(first, "FTX")).contains("rampę 3?:");
            assertThat(value(first, "QTY+21 (LIN 1)")).isEqualTo("QTY+21:48:PCE");

            ValidatedRow second = rows.get(1);
            assertThat(second.normalized()).containsEntry("requestedDeliveryDate", "2026-12-04")
                    .doesNotContainKey("deliveryLocationId");
            assertThat(lines(second)).containsExactly(
                    Map.of("lineNo", "1", "offerId", OFFER_A, "gtin", "5901234123457", "quantity", "10"));
        }

        @Test
        void unaRedefinesSeparatorsAndReleaseCharacter() {
            List<ValidatedRow> rows = EdifactOrders.validate(
                    EdifactOrders.messages(sample("orders_d96a_custom_una.edi")), LOOKUP, json);

            assertThat(rows).singleElement().satisfies(row -> {
                assertThat(row.valid()).isTrue();
                assertThat(row.sku()).isEqualTo("PO*77");
                assertThat(row.normalized()).containsEntry("requestedDeliveryDate", "2026-12-10");
                assertThat(lines(row)).containsExactly(Map.of("lineNo", "1", "offerId", OFFER_C,
                        "gtin", "5901234123471", "quantity", "5", "expectedUnitNet", "9.99"));
            });
        }

        @Test
        void messageLevelProblemsFailOnlyTheirRow() {
            List<ValidatedRow> rows = EdifactOrders.validate(
                    EdifactOrders.messages(sample("orders_d96a_row_errors.edi")), LOOKUP, json);

            assertThat(rows).hasSize(8).noneMatch(ValidatedRow::valid);
            assertThat(rows).extracting(r -> r.error().code()).containsExactly(
                    IssueCatalog.EDI_PRODUCT_UNMAPPED,
                    IssueCatalog.EDI_QTY_INVALID,
                    IssueCatalog.EDI_CONTROL_COUNT,
                    IssueCatalog.EDI_MESSAGE_UNSUPPORTED,
                    IssueCatalog.EDI_FUNCTION_UNSUPPORTED,
                    IssueCatalog.EDI_CONTROL_COUNT,
                    IssueCatalog.EDI_DATE_INVALID,
                    IssueCatalog.EDI_DUPLICATE_ORDER);
            assertThat(rows.getFirst().error().column()).isEqualTo("LIN 1");
            assertThat(rows.getFirst().error().message()).isEqualTo("GTIN 5901234000109 nie jest powiązany z ofertą");
            assertThat(rows.get(1).error().column()).isEqualTo("QTY+21 (LIN 1)");
            assertThat(rows.get(2).error().column()).isEqualTo("UNT");
            assertThat(rows.get(3).error().message()).contains("ORDERS:D:01B");
            assertThat(rows.get(5).error().column()).isEqualTo("CNT+2");
            assertThat(rows.get(6).error().column()).isEqualTo("DTM+2");
            assertThat(rows.get(7).error().message()).isEqualTo("Zamówienie powtórzone w komunikacie 1");
            assertThat(rows.get(7).sku()).isEqualTo("BAD-UNMAPPED");
        }
    }

    @Nested
    class Lines {

        private ValidatedRow single(String body) {
            String content = "UNB+UNOC:3+S+R+261127:1030+1'UNH+1+ORDERS:D:96A:UN'BGM+220+PO-1+9'" + body
                    + "UNT+" + (2 + body.chars().filter(c -> c == '\'').count() + 1) + "+1'UNZ+1+1'";
            return EdifactOrders.validate(EdifactOrders.messages(content), LOOKUP, json).getFirst();
        }

        @Test
        void uuidInPiaIsTheOfferIdItself() {
            ValidatedRow row = single("LIN+1++ABC-1:SA'PIA+1+" + OFFER_B + ":SA'QTY+21:3.000'");
            assertThat(row.valid()).isTrue();
            assertThat(lines(row)).containsExactly(Map.of("lineNo", "1", "offerId", OFFER_B, "quantity", "3"));
        }

        @Test
        void wrongGtinCheckDigitIsReportedAsGtinInvalid() {
            ValidatedRow row = single("LIN+1++5901234123450:EN'QTY+21:3'");
            assertThat(row.error().code()).isEqualTo(IssueCatalog.GTIN_INVALID);
        }

        @Test
        void fractionalQuantityAndBadPriceAreRejected() {
            assertThat(single("LIN+1++5901234123457:EN'QTY+21:2.5'").error().code())
                    .isEqualTo(IssueCatalog.EDI_QTY_INVALID);
            assertThat(single("LIN+1++5901234123457:EN'QTY+21:2'PRI+AAA:abc'").error().code())
                    .isEqualTo(IssueCatalog.EDI_PRICE_INVALID);
        }

        @Test
        void orderWithoutLinesOrNumberFails() {
            assertThat(single("DTM+2:20261201:102'").error().code()).isEqualTo(IssueCatalog.EDI_NO_LINES);
            String noBgm = "UNB+UNOC:3+S+R+261127:1030+1'UNH+1+ORDERS:D:96A:UN'LIN+1++5901234123457:EN'QTY+21:1'"
                    + "UNT+4+1'UNZ+1+1'";
            assertThat(EdifactOrders.validate(EdifactOrders.messages(noBgm), LOOKUP, json).getFirst().error().code())
                    .isEqualTo(IssueCatalog.EDI_DOCUMENT_NUMBER_MISSING);
        }

        @Test
        void unsupportedQualifiersAreWarningsAndUnmappedDeliveryPointFallsBackToDefault() {
            ValidatedRow row = single("DTM+63:20261201:102'NAD+IV+5901234000000::9'NAD+DP+5900000000000::9'"
                    + "LIN+1++5901234123457:EN'QTY+59:1'QTY+21:1'PRI+AAB:2.00'DTM+2:20261201:102'UNS+S'CNT+1:1'");
            assertThat(row.valid()).isTrue();
            assertThat(row.normalized()).doesNotContainKey("deliveryLocationId").containsEntry("deliveryGln",
                    "5900000000000");
            assertThat(row.values()).extracting(IssueValue::value).contains(
                    "Pominięto nieobsługiwane segmenty: DTM+63, NAD+IV, QTY+59, PRI+AAB, DTM+2 (pozycja), CNT+1",
                    "Miejsce dostawy GLN 5900000000000 nie jest zmapowane na lokalizację — zamówienie dostanie "
                            + "domyślny adres dostawy kupującego.");
        }
    }

    @Nested
    class Interchange {

        @ParameterizedTest(name = "{0}")
        @CsvSource(delimiter = '|', value = {
                "no UNB|UNH+1+ORDERS:D:96A:UN'UNT+2+1'UNZ+1+1'|musi zaczynać się segmentem UNB",
                "no UNZ|UNB+UNOC:3+S+R+261127:1030+1'UNH+1+ORDERS:D:96A:UN'UNT+2+1'|kończyć się segmentem UNZ",
                "UNZ count|UNB+UNOC:3+S+R+261127:1030+1'UNH+1+ORDERS:D:96A:UN'UNT+2+1'UNZ+2+1'|UNZ deklaruje 2",
                "UNZ ref|UNB+UNOC:3+S+R+261127:1030+1'UNH+1+ORDERS:D:96A:UN'UNT+2+1'UNZ+1+9'|Numer kontrolny UNZ",
                "missing UNT|UNB+UNOC:3+S+R+261127:1030+1'UNH+1+ORDERS:D:96A:UN'BGM+220+X+9'UNZ+1+1'|nie ma segmentu UNT",
                "nested UNH|UNB+UNOC:3+S+R+261127:1030+1'UNH+1+ORDERS:D:96A:UN'UNH+2+ORDERS:D:96A:UN'UNT+2+2'UNZ+1+1'|przed kolejnym UNH",
                "UNT alone|UNB+UNOC:3+S+R+261127:1030+1'UNT+2+1'UNZ+0+1'|bez UNH",
                "outside|UNB+UNOC:3+S+R+261127:1030+1'BGM+220+X+9'UNZ+0+1'|poza komunikatem",
                "empty|UNB+UNOC:3+S+R+261127:1030+1'UNZ+0+1'|nie zawiera komunikatów",
                "groups|UNB+UNOC:3+S+R+261127:1030+1'UNG+ORDERS+S+R'UNZ+1+1'|Grupy funkcjonalne",
                "two UNB|UNB+UNOC:3+S+R+261127:1030+1'UNB+UNOC:3+S+R+261127:1030+2'UNZ+1+1'|więcej niż jedną wymianę",
                "unterminated|UNB+UNOC:3+S+R+261127:1030+1'UNZ+0+1|nie jest zakończony",
                "dangling release|UNB+UNOC:3+S+R+261127:1030+1'UNZ+0+1?|Znak zwolnienia",
                "bad tag|UNB+UNOC:3+S+R+261127:1030+1'un h+1'UNZ+0+1'|nieprawidłowy znacznik"})
        void envelopeErrorsRejectTheWholeFile(String name, String content, String message) {
            assertThatThrownBy(() -> EdifactOrders.messages(content))
                    .isInstanceOf(ImportParser.FileRejected.class)
                    .hasMessageContaining(message);
        }

        @Test
        void unaMustBeCompleteAndUnambiguous() {
            assertThatThrownBy(() -> EdifactParser.parse("UNA:+"))
                    .isInstanceOf(ImportParser.FileRejected.class).hasMessageContaining("niepełny");
            assertThatThrownBy(() -> EdifactParser.parse("UNA::.? 'UNB'"))
                    .isInstanceOf(ImportParser.FileRejected.class).hasMessageContaining("niejednoznaczne");
            assertThatThrownBy(() -> EdifactParser.parse("  "))
                    .isInstanceOf(ImportParser.FileRejected.class).hasMessageContaining("pusty");
        }

        @Test
        void segmentsKeepEmptyElementsAndReleasedCharacters() {
            List<Segment> segs = EdifactParser.parse("\uFEFFUNB+A?+B:1++C?'D'\r\nUNZ+0'");
            assertThat(segs).hasSize(2);
            Segment unb = segs.getFirst();
            assertThat(unb.tag()).isEqualTo("UNB");
            assertThat(unb.value(0, 0)).isEqualTo("A+B");
            assertThat(unb.value(0, 1)).isEqualTo("1");
            assertThat(unb.value(1)).isEmpty();
            assertThat(unb.value(2)).isEqualTo("C'D");
            assertThat(unb.value(7, 3)).isEmpty();
            assertThat(segs.get(1).index()).isEqualTo(2);
        }

        @Test
        void detectionNeedsUnaOrUnb() {
            assertThat(EdifactOrders.isEdifact("UNA:+.? 'UNB+")).isTrue();
            assertThat(EdifactOrders.isEdifact("\n UNB+UNOC:3")).isTrue();
            assertThat(EdifactOrders.isEdifact("UNBEKANNT;1")).isFalse();
            assertThat(EdifactOrders.isEdifact("sku;cena\nA;1")).isFalse();
            assertThat(EdifactOrders.isEdifact(null)).isFalse();
        }
    }

    @ParameterizedTest(name = "{0}/{1} → {2}")
    @CsvSource({"20261201,102,2026-12-01", "202612011530,203,2026-12-01", "261201,101,2026-12-01",
            "20261201,,2026-12-01", "2026120,102,", "20261201,999,", "20261301,102,"})
    void dtmFormats(String value, String format, String expected) {
        LocalDate date = EdifactOrders.date(value, format);
        assertThat(date == null ? null : date.toString()).isEqualTo(expected);
    }

    @Test
    void catalogMatchMustBeActiveAndOfOneSeller() {
        Map<String, Object> a = Map.of("id", "of-a", "sellerId", "s1", "status", "ACTIVE");
        Map<String, Object> b = Map.of("id", "of-b", "sellerId", "s2", "status", "ACTIVE");
        Map<String, Object> paused = Map.of("id", "of-p", "sellerId", "s1", "status", "PAUSED");
        assertThat(EdifactOrders.pickOffer(List.of(paused, a), null)).contains("of-a");
        assertThat(EdifactOrders.pickOffer(List.of(a, b), null)).isEmpty();
        assertThat(EdifactOrders.pickOffer(List.of(a, b), "s2")).contains("of-b");
        assertThat(EdifactOrders.pickOffer(List.of(paused), "s1")).isEmpty();
        assertThat(EdifactOrders.pickOffer(null, null)).isEmpty();
    }
}
