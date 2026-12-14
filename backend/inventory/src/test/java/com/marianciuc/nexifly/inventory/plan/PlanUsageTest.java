package com.marianciuc.nexifly.inventory.plan;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

class PlanUsageTest {

    private static Clock at(String instant) {
        return Clock.fixed(Instant.parse(instant), ZoneOffset.UTC);
    }

    @Test
    void period_usesWarsawZone_atMonthBoundary() {
        assertThat(PlanUsage.period(at("2026-12-31T22:59:00Z"))).isEqualTo("2026-12");
        assertThat(PlanUsage.period(at("2026-12-31T23:01:00Z"))).isEqualTo("2027-01");
    }

    @Test
    void period_followsSummerTime() {
        assertThat(PlanUsage.period(at("2026-06-30T21:59:00Z"))).isEqualTo("2026-06");
        assertThat(PlanUsage.period(at("2026-06-30T22:01:00Z"))).isEqualTo("2026-07");
    }
}
