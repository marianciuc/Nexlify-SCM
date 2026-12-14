package com.marianciuc.nexifly.billing.ksef;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

/** Plan decision 13: pause min(2^(n−1), 60) min or Retry-After; 24 h without an invoice reference; no cap after. */
class KsefRetryPolicyTest {

    static final Instant FIRST = Instant.parse("2026-12-07T10:00:00Z");

    @Test
    void pauseDoublesFromOneMinuteCappedAtSixty() {
        assertThat(KsefRetryPolicy.next(1, FIRST, FIRST, null, false)).contains(FIRST.plus(Duration.ofMinutes(1)));
        assertThat(KsefRetryPolicy.next(2, FIRST, FIRST, null, false)).contains(FIRST.plus(Duration.ofMinutes(2)));
        assertThat(KsefRetryPolicy.next(3, FIRST, FIRST, null, false)).contains(FIRST.plus(Duration.ofMinutes(4)));
        assertThat(KsefRetryPolicy.next(7, FIRST, FIRST, null, false)).contains(FIRST.plus(Duration.ofMinutes(60)));
        assertThat(KsefRetryPolicy.pause(6)).isEqualTo(Duration.ofMinutes(32));
        assertThat(KsefRetryPolicy.pause(40)).isEqualTo(Duration.ofMinutes(60));
        assertThat(KsefRetryPolicy.pause(0)).isEqualTo(Duration.ofMinutes(1));
    }

    @Test
    void retryAfterWinsWhenLonger() {
        Instant now = FIRST.plus(Duration.ofMinutes(5));
        assertThat(KsefRetryPolicy.next(1, FIRST, now, Duration.ofMinutes(10), false))
                .contains(now.plus(Duration.ofMinutes(10)));
        // a shorter Retry-After never shortens the pause
        assertThat(KsefRetryPolicy.next(3, FIRST, now, Duration.ofSeconds(5), false))
                .contains(now.plus(Duration.ofMinutes(4)));
    }

    @Test
    void givesUpAfter24hWithoutInvoiceRef() {
        assertThat(KsefRetryPolicy.next(30, FIRST, FIRST.plus(Duration.ofHours(24)).minusSeconds(1), null, false))
                .isPresent();
        assertThat(KsefRetryPolicy.next(30, FIRST, FIRST.plus(Duration.ofHours(24)), null, false)).isEmpty();
        assertThat(KsefRetryPolicy.next(30, FIRST, FIRST.plus(Duration.ofDays(3)), null, false)).isEmpty();
        // nothing tried yet: never gives up
        assertThat(KsefRetryPolicy.next(1, null, FIRST.plus(Duration.ofDays(3)), null, false)).isPresent();
    }

    @Test
    void neverGivesUpOnceKsefHasTheInvoice() {
        Instant later = FIRST.plus(Duration.ofDays(10));
        assertThat(KsefRetryPolicy.next(500, FIRST, later, null, true)).contains(later.plus(Duration.ofMinutes(60)));
    }
}
