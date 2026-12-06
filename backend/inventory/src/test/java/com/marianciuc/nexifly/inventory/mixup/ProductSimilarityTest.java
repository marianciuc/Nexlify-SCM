package com.marianciuc.nexifly.inventory.mixup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.within;

import java.math.BigDecimal;
import java.util.UUID;

import com.marianciuc.nexifly.inventory.mixup.ProductSimilarity.ProductFacts;
import org.junit.jupiter.api.Test;

class ProductSimilarityTest {

    final ProductSimilarity sim = new ProductSimilarity(MixupProperties.defaults());

    static ProductFacts facts(String name, String group, String brand, String gtin, String loc, String cost) {
        return new ProductFacts(UUID.randomUUID(), name, group, brand, gtin, loc, cost == null ? null : new BigDecimal(cost));
    }

    @Test
    void sameGroupSimilarNameNeighbourBinScoresAboveThreshold() {
        double score = sim.score(facts("Taśma pakowa 48mm brąz", "Taśmy", null, null, "A-01", null),
                facts("Taśma pakowa 48mm przezr.", "Taśmy", null, null, "A-02", null));
        assertThat(score).isGreaterThanOrEqualTo(0.50);
    }

    @Test
    void unrelatedProductsScoreBelow() {
        double score = sim.score(facts("Folia stretch", "Folie", "Stretchpol", null, "A-01", "10.00"),
                facts("Rękawice nitrylowe", "Rękawice", "Nitril", null, "C-09", "30.00"));
        assertThat(score).isLessThan(0.50);
    }

    @Test
    void missingFeaturesAreExcludedFromTheDenominator() {
        ProductFacts empty = new ProductFacts(UUID.randomUUID(), null, null, null, null, null, null);
        assertThatCode(() -> sim.score(empty, empty)).doesNotThrowAnyException();
        assertThat(sim.score(empty, empty)).isZero();
        assertThat(sim.score(empty, facts("Folia", "Folie", "X", "5901234123457", "A-01", "1.00"))).isZero();
        assertThat(sim.score(facts("  ", "", "", "12", "", "0"), facts("  ", "", "", "12", "", "0"))).isZero();
        // identical names and nothing else: the name is the only present feature, so it is the whole score
        assertThat(sim.score(facts("Taśma pakowa", null, null, null, null, null),
                facts("Taśma pakowa", null, null, null, null, null))).isCloseTo(1.0, within(1e-9));
        // a present feature that does not match pulls the score down, an absent one does not
        double withMismatchingGroup = sim.score(facts("Taśma pakowa", "A", null, null, null, null),
                facts("Taśma pakowa", "B", null, null, null, null));
        assertThat(withMismatchingGroup).isCloseTo(0.35 / 0.60, within(1e-9));
    }

    @Test
    void groupOrBrandIsPresentWhenBothHaveOneAndCountsOnce() {
        // names missing: only the group/brand feature can score; denominator = name 0.35 + group/brand 0.25
        assertThat(sim.score(facts(null, "Taśmy", "Tesa", null, null, null), facts(null, "taśmy", "Inna", null, null, null)))
                .isCloseTo(0.25 / 0.60, within(1e-9));
        assertThat(sim.score(facts(null, "A", "Tesa", null, null, null), facts(null, "B", "TESA", null, null, null)))
                .isCloseTo(0.25 / 0.60, within(1e-9));
        assertThat(sim.score(facts(null, "Taśmy", "Tesa", null, null, null), facts(null, "taśmy", "tesa", null, null, null)))
                .isCloseTo(0.25 / 0.60, within(1e-9));
        // only one side has a group: the feature is absent, not a mismatch
        assertThat(sim.score(facts("Taśma", "Taśmy", null, null, null, null), facts("Taśma", null, null, null, null, null)))
                .isCloseTo(1.0, within(1e-9));
    }

    @Test
    void gtinPrefixNeedsSevenDigitsOnBothSides() {
        assertThat(sim.score(facts(null, null, null, "5901234123457", null, "10.00"),
                facts(null, null, null, "5901234999990", null, "11.00"))).isCloseTo(0.30 / 0.65, within(1e-9));
        assertThat(sim.score(facts(null, null, null, "5901234123457", null, "10.00"),
                facts(null, null, null, "5909999999990", null, "14.00"))).isZero();
        // one GTIN missing or short: the feature is absent; only the cost (present, close) scores
        assertThat(sim.score(facts(null, null, null, "5901234123457", null, "10.00"),
                facts(null, null, null, "123", null, "11.00"))).isCloseTo(0.15 / 0.50, within(1e-9));
    }

    @Test
    void locationIsPresentOnlyWhenBothLieInANonDefaultLocation() {
        // locationCode null = blank or the warehouse's default location
        assertThat(sim.score(facts("Taśma", null, null, null, "A-01", null), facts("Taśma", null, null, null, "A-02", null)))
                .isCloseTo(1.0, within(1e-9));
        assertThat(sim.score(facts("Taśma", null, null, null, "A-01", null), facts("Taśma", null, null, null, "B-02", null)))
                .isCloseTo(0.35 / 0.45, within(1e-9));
        assertThat(sim.score(facts("Taśma", null, null, null, "A-01", null), facts("Taśma", null, null, null, null, null)))
                .isCloseTo(1.0, within(1e-9));
    }

    @Test
    void costNeedsPositiveValuesOnBothSides() {
        assertThat(sim.score(facts("Taśma", null, null, null, null, "10.00"), facts("Taśma", null, null, null, null, "0")))
                .isCloseTo(1.0, within(1e-9));
        assertThat(sim.score(facts("Taśma", null, null, null, null, "10.00"), facts("Taśma", null, null, null, null, "30")))
                .isCloseTo(0.35 / 0.50, within(1e-9));
    }

    @Test
    void lookAlikesWithoutGroupBrandGtinScoreAboveTheThreshold() {
        ProductFacts brown = facts("Taśma pakowa 48 mm brązowa", null, null, null, null, "2.00");
        ProductFacts clear = facts("Taśma pakowa 48 mm przezroczysta", null, null, null, null, "2.10");
        assertThat(sim.score(brown, clear)).isGreaterThanOrEqualTo(0.50);
        assertThat(sim.pairScore(sim.prepare(brown), sim.prepare(clear), 0)).isGreaterThanOrEqualTo(0.50);
    }

    @Test
    void nameFloorBlocksUnrelatedNamesWhateverElseMatches() {
        ProductFacts a = facts("Taśma pakowa 48 mm brązowa", "G", "B", "5901234000011", "A-01", "2.00");
        ProductFacts b = facts("Rękawice nitrylowe zimowe", "G", "B", "5901234000028", "A-02", "2.00");
        assertThat(sim.score(a, b)).isGreaterThanOrEqualTo(0.50); // everything but the name agrees
        assertThat(sim.pairScore(sim.prepare(a), sim.prepare(b), 0)).isEqualTo(-1);
        assertThat(sim.pairScore(sim.prepare(a), sim.prepare(b), 0.15)).isEqualTo(-1); // a remembered pair too
    }

    @Test
    void memoryBonusIsAddedAfterNormalisationAndCappedAtOne() {
        ProductSimilarity.Prepared a = sim.prepare(facts("Taśma pakowa 48 mm brązowa", null, null, null, null, null));
        ProductSimilarity.Prepared b = sim.prepare(facts("Taśma pakowa 48 mm przezroczysta", null, null, null, null, null));
        double plain = sim.pairScore(a, b, 0);
        assertThat(sim.pairScore(a, b, 0.15)).isCloseTo(Math.min(1.0, plain + 0.15), within(1e-9));
        assertThat(sim.pairScore(a, a, 0.15)).isCloseTo(1.0, within(1e-9));
    }

    @Test
    void adjacentLocationMeansSameCodeUpToTheLastDashSegment() {
        assertThat(sim.adjacent("A-01", "A-02")).isTrue();
        assertThat(sim.adjacent("A-01-02", "A-01-03")).isTrue();
        assertThat(sim.adjacent("A-01", "A-01")).isTrue();
        assertThat(sim.adjacent("MAIN", "MAIN")).isTrue();
        assertThat(sim.adjacent("A-01", "B-01")).isFalse();
        assertThat(sim.adjacent("A-01-02", "A-02-02")).isFalse();
        assertThat(sim.adjacent("MAIN", "DOCK")).isFalse();
        assertThat(sim.adjacent(null, "A-01")).isFalse();
        assertThat(sim.adjacent("", "")).isFalse();
    }

    @Test
    void scoreStaysInsideZeroOne() {
        ProductFacts a = facts("Taśma pakowa 48mm", "Taśmy", "Tesa", "5901234123457", "A-01", "10.00");
        double score = sim.score(a, a);
        assertThat(score).isBetween(0.0, 1.0);
        assertThat(score).isCloseTo(1.0, within(1e-9));
    }

    @Test
    void quantityRatioIsMinOverMax() {
        assertThat(sim.quantityComparable(4, 5)).isTrue();
        assertThat(sim.quantityComparable(1, 40)).isFalse();
        assertThat(sim.quantityComparable(5, 10)).isTrue();
        assertThat(sim.quantityComparable(4, 10)).isFalse();
    }
}
