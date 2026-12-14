package com.marianciuc.nexifly.analytics.forecast.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Spec §5.8 and §14.5. */
class LeadTimeEstimatorTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 8);
    private static final UUID SUPPLIER = UUID.randomUUID();

    private static Instant noon(int y, int m, int d) {
        return LocalDate.of(y, m, d).atTime(12, 0).atZone(NexlifyTime.ZONE).toInstant();
    }

    private static ReceiptLine line(UUID po, String poNumber, LocalDate orderDate, Instant sentAt, Instant postedAt,
            boolean reversed) {
        return new ReceiptLine(UUID.randomUUID(), "PZ/" + postedAt, po, poNumber, SUPPLIER, "Dostawca", orderDate,
                sentAt, postedAt, reversed);
    }

    private static LeadTime.Observation obs(int days, LocalDate receipt) {
        return new LeadTime.Observation("ZZ/" + days, "Dostawca", receipt.minusDays(days), receipt, "PZ", days);
    }

    @Test
    void example14_5() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();
        List<ReceiptLine> lines = List.of(
                line(a, "ZZ/2026/11/0004", LocalDate.of(2026, 11, 2), noon(2026, 11, 3), noon(2026, 11, 10), false),
                line(a, "ZZ/2026/11/0004", LocalDate.of(2026, 11, 2), noon(2026, 11, 3), noon(2026, 11, 14), false),
                line(b, "ZZ/2026/11/0007", LocalDate.of(2026, 11, 12), null, noon(2026, 11, 20), true),
                line(b, "ZZ/2026/11/0007", LocalDate.of(2026, 11, 12), null, noon(2026, 11, 21), false),
                line(c, "ZZ/2026/11/0009", LocalDate.of(2026, 11, 20), noon(2026, 11, 22), noon(2026, 11, 27), false));

        List<LeadTime.Observation> observations = LeadTimeEstimator.observations(lines, TODAY);

        assertThat(observations).extracting(LeadTime.Observation::days).containsExactlyInAnyOrder(7, 9, 5);
        LeadTime lt = LeadTimeEstimator.estimate(null, observations, observations, 14);
        assertThat(lt.days()).isCloseTo(7.0, within(1e-9));
        assertThat(lt.sdDays()).isCloseTo(2.0, within(1e-9));
        assertThat(lt.source()).isEqualTo(LeadTimeSource.OBSERVED_PRODUCT);
        assertThat(lt.observations()).hasSize(3);
    }

    @Test
    void overrideWins() {
        List<LeadTime.Observation> o = List.of(obs(5, TODAY), obs(6, TODAY), obs(7, TODAY));
        LeadTime lt = LeadTimeEstimator.estimate(21, o, o, 14);
        assertThat(lt.source()).isEqualTo(LeadTimeSource.OVERRIDE);
        assertThat(lt.days()).isEqualTo(21.0);
        assertThat(lt.sdDays()).isZero();
    }

    @Test
    void supplierFallbackThenDefault14() {
        List<LeadTime.Observation> pair = List.of(obs(5, TODAY), obs(6, TODAY));
        List<LeadTime.Observation> supplier = List.of(obs(5, TODAY), obs(6, TODAY), obs(10, TODAY));
        LeadTime fromSupplier = LeadTimeEstimator.estimate(null, pair, supplier, 14);
        assertThat(fromSupplier.source()).isEqualTo(LeadTimeSource.OBSERVED_SUPPLIER);
        assertThat(fromSupplier.days()).isCloseTo(7.0, within(1e-9));

        LeadTime def = LeadTimeEstimator.estimate(null, pair, pair, 14);
        assertThat(def.source()).isEqualTo(LeadTimeSource.DEFAULT);
        assertThat(def.days()).isEqualTo(14.0);
        assertThat(def.sdDays()).isZero();
        assertThat(def.observations()).isEmpty();
    }

    @Test
    void negativeDropped() {
        UUID a = UUID.randomUUID();
        List<ReceiptLine> lines = List.of(
                line(a, "ZZ/1", LocalDate.of(2026, 11, 2), noon(2026, 11, 10), noon(2026, 11, 5), false));
        assertThat(LeadTimeEstimator.observations(lines, TODAY)).isEmpty();
    }

    @Test
    void olderThan365Ignored() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        List<ReceiptLine> lines = List.of(
                line(a, "ZZ/old", LocalDate.of(2025, 11, 1), noon(2025, 11, 2), noon(2025, 11, 9), false),
                line(b, "ZZ/new", LocalDate.of(2025, 12, 9), noon(2025, 12, 9), noon(2025, 12, 12), false));
        assertThat(LeadTimeEstimator.observations(lines, TODAY)).extracting(LeadTime.Observation::days)
                .containsExactly(3);
    }

    @Test
    void lastTenOnly() {
        List<LeadTime.Observation> o = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            // the two oldest receipts are 100 days, the ten latest 10 days
            o.add(obs(i < 2 ? 100 : 10, TODAY.minusDays(30 - i)));
        }
        LeadTime lt = LeadTimeEstimator.estimate(null, o, o, 14);
        assertThat(lt.observations()).hasSize(10);
        assertThat(lt.days()).isEqualTo(10.0);
        assertThat(lt.sdDays()).isZero();
    }
}
