package com.marianciuc.nexifly.billing.settlement.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class AgingBucketsTest {

    @Test
    void boundariesFallIntoTheDocumentedBuckets() {
        assertThat(AgingBuckets.of(0)).isEqualTo("NOT_DUE");
        assertThat(AgingBuckets.of(-3)).isEqualTo("NOT_DUE");
        assertThat(AgingBuckets.of(1)).isEqualTo("D1_30");
        assertThat(AgingBuckets.of(30)).isEqualTo("D1_30");
        assertThat(AgingBuckets.of(31)).isEqualTo("D31_60");
        assertThat(AgingBuckets.of(60)).isEqualTo("D31_60");
        assertThat(AgingBuckets.of(61)).isEqualTo("D61_90");
        assertThat(AgingBuckets.of(90)).isEqualTo("D61_90");
        assertThat(AgingBuckets.of(91)).isEqualTo("D90_PLUS");
        assertThat(AgingBuckets.of(100_000)).isEqualTo("D90_PLUS");
    }

    @Test
    void nullDaysIsNotDue() {
        assertThat(AgingBuckets.of(null)).isEqualTo("NOT_DUE");
    }

    @Test
    void bucketsAreInOrderAndKnown() {
        assertThat(AgingBuckets.BUCKETS).containsExactly("NOT_DUE", "D1_30", "D31_60", "D61_90", "D90_PLUS");
        assertThat(AgingBuckets.isBucket("D31_60")).isTrue();
        assertThat(AgingBuckets.isBucket("X")).isFalse();
        assertThat(AgingBuckets.isBucket(null)).isFalse();
    }

    @Test
    void sqlRangesAgreeWithOf() {
        for (String b : AgingBuckets.BUCKETS) {
            int[] r = AgingBuckets.range(b);
            assertThat(AgingBuckets.of(r[0])).isEqualTo(b);
            assertThat(AgingBuckets.of(r[1])).isEqualTo(b);
        }
        assertThat(List.of(AgingBuckets.range("D90_PLUS")[1])).containsExactly(Integer.MAX_VALUE);
    }
}
