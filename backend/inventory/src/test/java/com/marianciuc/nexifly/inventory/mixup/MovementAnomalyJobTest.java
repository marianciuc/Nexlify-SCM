package com.marianciuc.nexifly.inventory.mixup;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class MovementAnomalyJobTest {

    @Test
    void oneFailingCompanyDoesNotStopTheOthers() {
        MovementAnomalyRules rules = mock(MovementAnomalyRules.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        when(jdbc.queryForList(any(String.class), eq(UUID.class))).thenReturn(List.of(a, b));
        when(rules.run(eq(a), any())).thenThrow(new IllegalStateException("boom"));
        when(rules.run(eq(b), any())).thenReturn(2);
        new MovementAnomalyJob(rules, jdbc, Clock.fixed(Instant.parse("2026-12-06T02:15:00Z"), ZoneOffset.UTC)).run();
        verify(rules).run(eq(b), any());
    }
}
