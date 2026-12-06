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
    void missingFieldsDoNotThrowAndScoreZeroForThatFeature() {
        ProductFacts empty = new ProductFacts(UUID.randomUUID(), null, null, null, null, null, null);
        assertThatCode(() -> sim.score(empty, empty)).doesNotThrowAnyException();
        assertThat(sim.score(empty, empty)).isZero();
        assertThat(sim.score(empty, facts("Folia", "Folie", "X", "5901234123457", "A-01", "1.00"))).isZero();
        assertThat(sim.score(facts("  ", "", "", "12", "", "0"), facts("  ", "", "", "12", "", "0"))).isZero();
    }

    @Test
    void groupOrBrandCountsOnceAndIsCaseInsensitive() {
        assertThat(sim.score(facts(null, "Taśmy", "Tesa", null, null, null), facts(null, "taśmy", "Inna", null, null, null)))
                .isCloseTo(0.25, within(1e-9));
        assertThat(sim.score(facts(null, "A", "Tesa", null, null, null), facts(null, "B", "TESA", null, null, null)))
                .isCloseTo(0.25, within(1e-9));
        assertThat(sim.score(facts(null, "Taśmy", "Tesa", null, null, null), facts(null, "taśmy", "tesa", null, null, null)))
                .isCloseTo(0.25, within(1e-9));
    }

    @Test
    void gtinManufacturerPrefixAndCostWithinTwentyPercentAddTheirWeights() {
        assertThat(sim.score(facts(null, null, null, "5901234123457", null, "10.00"),
                facts(null, null, null, "5901234999990", null, "11.00"))).isCloseTo(0.30, within(1e-9));
        assertThat(sim.score(facts(null, null, null, "5901234123457", null, "10.00"),
                facts(null, null, null, "5909999999990", null, "14.00"))).isZero();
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
