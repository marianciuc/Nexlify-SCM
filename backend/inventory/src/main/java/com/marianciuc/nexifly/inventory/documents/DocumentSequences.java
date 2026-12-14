package com.marianciuc.nexifly.inventory.documents;

import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.time.NexlifyTime;

/**
 * Stock document numbers {@code {TYPE}/{WH}/{YYYY}/{MM}/{seq}} (vault 34 §4), gap-free per warehouse, type and month:
 * one upsert-increment whose row lock is held until the posting transaction commits.
 */
@Component
public class DocumentSequences {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public DocumentSequences(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public String next(UUID warehouseId, String warehouseCode, String type) {
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        String period = "%04d/%02d".formatted(today.getYear(), today.getMonthValue());
        Integer value = jdbc.queryForObject("""
                INSERT INTO stock_document_sequences (warehouse_id, type, period, last_no) VALUES (?, ?, ?, 1)
                ON CONFLICT (warehouse_id, type, period) DO UPDATE SET last_no = stock_document_sequences.last_no + 1
                RETURNING last_no
                """, Integer.class, warehouseId, type, period);
        return "%s/%s/%s/%04d".formatted(type, warehouseCode, period, value);
    }
}
