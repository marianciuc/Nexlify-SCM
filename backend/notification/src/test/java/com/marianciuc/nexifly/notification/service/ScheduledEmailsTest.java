package com.marianciuc.nexifly.notification.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Digest windows (note 12 §5): hourly = next full hour, daily = next 17:00 Europe/Warsaw. */
class ScheduledEmailsTest {

    @ParameterizedTest
    @CsvSource({
            "HOURLY, 2026-11-27T10:20:00Z, 2026-11-27T11:00:00Z",
            "HOURLY, 2026-11-27T10:00:00Z, 2026-11-27T11:00:00Z",
            "DAILY,  2026-11-27T10:20:00Z, 2026-11-27T16:00:00Z",
            "DAILY,  2026-11-27T16:00:00Z, 2026-11-28T16:00:00Z",
            "DAILY,  2026-07-01T20:00:00Z, 2026-07-02T15:00:00Z"})
    void sendAfterIsTheEndOfTheWindow(String digest, Instant now, Instant expected) {
        assertThat(ScheduledEmails.sendAfter(digest, now))
                .isEqualTo(expected);
    }
}
