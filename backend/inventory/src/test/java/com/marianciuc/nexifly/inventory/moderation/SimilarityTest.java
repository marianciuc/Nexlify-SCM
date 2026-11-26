package com.marianciuc.nexifly.inventory.moderation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** T-CAT-03: normalisation, pg_trgm-compatible name similarity and the weighted score (vault 33 §4.2). */
class SimilarityTest {

    private static final List<String> CLEANING = List.of("chemicals", "chemicals-cleaning");
    private static final List<String> DEGREASERS = List.of("chemicals", "chemicals-degreasers");
    private static final List<String> FOILS = List.of("packaging", "packaging-foils");
    private static final Map<String, String> ALIASES = Map.of("chem pol", "chempol", "professional", "pro");

    @Test
    void normalisesUnitsDiacriticsAndStopWords() {
        assertThat(Similarity.normalizeName("ChemPol Pro Cleaner 5000 ml", Map.of())).isEqualTo("chempol pro cleaner 5 l");
        assertThat(Similarity.normalizeName("Folia stretch 23mic 50cm 2,4kg", Map.of()))
                .isEqualTo("folia stretch 23 um 500 mm 2.4 kg");
        assertThat(Similarity.normalizeName("Folia stretch 23 µm, 500 mm, 2,4 kg", Map.of()))
                .isEqualTo("folia stretch 23 um 500 mm 2.4 kg");
        assertThat(Similarity.normalizeName("Rękawice nitrylowe L, 100 szt.", Map.of()))
                .isEqualTo("rekawice nitrylowe l 100");
        assertThat(Similarity.normalizeName("Płyn Chem-Pol Professional", ALIASES)).isEqualTo("plyn chempol pro");
    }

    @Test
    void trigramMatchesPgTrgmSemantics() {
        assertThat(Similarity.trigram("word", "word")).isEqualTo(1.0);
        assertThat(Similarity.trigram("abc", "xyz")).isZero();
        // pg_trgm: similarity('word', 'two words') = 4/11 ≈ 0.363636
        assertThat(Similarity.trigram("word", "two words")).isCloseTo(0.3636, within(0.001));
        assertThat(Similarity.trigram("", "word")).isZero();
    }

    @Test
    void capacityParsing() {
        assertThat(Similarity.capacityLitres("5000 ml")).isEqualByComparingTo("5");
        assertThat(Similarity.capacityLitres("0,75")).isEqualByComparingTo("0.75");
        assertThat(Similarity.capacityLitres("10 l")).isEqualByComparingTo("10");
        assertThat(Similarity.capacityLitres(null)).isNull();
    }

    @Test
    void identicalProductsScoreOne() {
        var a = features("Środek czyszczący ChemPol Pro 5 l", "ChemPol", CLEANING, "5", "11.5");
        assertThat(Similarity.score(a, a, Map.of())).isEqualTo(1.0);
    }

    @Test
    void sameProductWrittenDifferentlyIsLikelyDuplicate() {
        var a = features("Folia stretch 23 µm, 500 mm, 2,4 kg", "Folmax", FOILS, null, null);
        var b = features("Folia stretch 23mic 50cm 2.4kg", "FOLMAX", FOILS, null, null);
        assertThat(Similarity.score(a, b, Map.of())).isGreaterThanOrEqualTo(Similarity.REVIEW);
    }

    @Test
    void capacityVetoSeparatesSizes() {
        var five = features("ChemPol Odtłuszczacz Pro 5 l", "ChemPol", DEGREASERS, "5", null);
        var twentyFive = features("ChemPol Odtłuszczacz Pro 25 l", "ChemPol", DEGREASERS, "25", null);
        assertThat(Similarity.vetoed(five, twentyFive)).isTrue();
        assertThat(Similarity.score(five, twentyFive, Map.of())).isZero();
    }

    @Test
    void weightedFormulaWithAttributes() {
        // name 1, brand 0, attrs 1 (capacity), category 0.5 → 0.45 + 0 + 0.25 + 0.05 = 0.75
        var a = features("odtluszczacz pro", "ChemPol", CLEANING, "5", null);
        var b = features("odtluszczacz pro", "Other", DEGREASERS, "5", null);
        assertThat(Similarity.score(a, b, Map.of())).isEqualTo(0.75);
    }

    @Test
    void attributesLeftOutAreRenormalised() {
        // name 1, brand 0.5 (one side empty), category 1, no attributes → (0.45 + 0.10 + 0.10) / 0.75 = 0.8667
        var a = features("tasma pakowa", "", FOILS, null, null);
        var b = features("tasma pakowa", "PakSerwis", FOILS, null, null);
        assertThat(Similarity.score(a, b, Map.of())).isEqualTo(0.87);
    }

    @Test
    void brandAliasesAreCanonicalised() {
        assertThat(Similarity.brand("Chem-Pol", "ChemPol", s -> ALIASES.getOrDefault(s, s))).isEqualTo(1.0);
        assertThat(Similarity.brand("Folmax", "ChemPol", s -> s)).isZero();
        assertThat(Similarity.brand("", "ChemPol", s -> s)).isEqualTo(0.5);
    }

    @Test
    void categoryComponent() {
        assertThat(Similarity.category(CLEANING, CLEANING)).isEqualTo(1.0);
        assertThat(Similarity.category(CLEANING, DEGREASERS)).isEqualTo(0.5);
        assertThat(Similarity.category(CLEANING, FOILS)).isZero();
    }

    private static Similarity.Features features(String name, String brand, List<String> path, String capacity,
                                                String ph) {
        return new Similarity.Features(name, brand, path, capacity == null ? null : new BigDecimal(capacity),
                ph == null ? null : new BigDecimal(ph));
    }
}
