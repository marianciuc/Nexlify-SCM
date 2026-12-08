package com.marianciuc.nexifly.analytics.forecast.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** Spec §5.4 and §14.2 (Syntetos–Boylan). */
class DemandClassifierTest {

    @Test
    void example14_2Intermittent() {
        Classification c = DemandClassifier.classify(new double[] {0, 0, 5, 0, 0, 0, 4, 0, 6});

        assertThat(c.adi()).isCloseTo(3.0, within(1e-12));
        assertThat(c.cv2()).isCloseTo(0.04, within(1e-12));
        assertThat(c.demandClass()).isEqualTo(DemandClass.INTERMITTENT);
    }

    @Test
    void thresholdsInclusive() {
        assertThat(DemandClassifier.of(1.32, 0.49)).isEqualTo(DemandClass.SMOOTH);
        assertThat(DemandClassifier.of(1.33, 0.49)).isEqualTo(DemandClass.INTERMITTENT);
        assertThat(DemandClassifier.of(1.32, 0.50)).isEqualTo(DemandClass.ERRATIC);
        assertThat(DemandClassifier.of(1.33, 0.50)).isEqualTo(DemandClass.LUMPY);
    }

    @Test
    void singleNonZeroWeekCv2IsZero() {
        Classification c = DemandClassifier.classify(new double[] {0, 0, 7, 0});

        assertThat(c.cv2()).isZero();
        assertThat(c.adi()).isEqualTo(4.0);
        assertThat(c.demandClass()).isEqualTo(DemandClass.INTERMITTENT);
    }

    @Test
    void usesOnlyLast52Weeks() {
        double[] y = new double[60];
        Arrays.fill(y, 5);
        for (int i = 0; i < 8; i++) {
            y[i] = i % 2 == 0 ? 0 : 500;
        }

        Classification c = DemandClassifier.classify(y);

        assertThat(c.adi()).isEqualTo(1.0);
        assertThat(c.cv2()).isZero();
        assertThat(c.demandClass()).isEqualTo(DemandClass.SMOOTH);
    }

    @Test
    void erraticWhenSizesVary() {
        Classification c = DemandClassifier.classify(new double[] {1, 20, 1, 30, 2, 25});

        assertThat(c.demandClass()).isEqualTo(DemandClass.ERRATIC);
    }

    @Test
    void noDemandCannotBeClassified() {
        assertThatThrownBy(() -> DemandClassifier.classify(new double[] {0, 0, 0}))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
