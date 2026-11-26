package com.marianciuc.nexifly.inventory.common;

import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Human document numbers {@code <PREFIX>/<yyyy>/<MM>/<nnnn>} per company (PZ, PZK, WZ, MM, RW, PW, INW, UM, …).
 * Race-safe: one upsert-increment statement on {@code document_counters}. Runs in the caller's transaction.
 */
@Component
public class DocumentNumbering {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public DocumentNumbering(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public String next(UUID companyId, String prefix) {
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        String period = "%04d/%02d".formatted(today.getYear(), today.getMonthValue());
        Integer value = jdbc.queryForObject("""
                INSERT INTO document_counters (company_id, prefix, period, last_value) VALUES (?, ?, ?, 1)
                ON CONFLICT (company_id, prefix, period) DO UPDATE SET last_value = document_counters.last_value + 1
                RETURNING last_value
                """, Integer.class, companyId, prefix, period);
        return "%s/%s/%04d".formatted(prefix, period, value);
    }
}
