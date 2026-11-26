package com.marianciuc.nexifly.logistic.common;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Gap-tolerant human numbers (`DST/2026/11/0087`, `TR-0412`, `CMR/2026/11/0412`) from {@code number_sequences}. */
@Component
public class NumberSequences {

    private final JdbcTemplate jdbc;

    public NumberSequences(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Atomically increments {@code key}, starting after {@code floor} on first use. */
    public long next(String key, long floor) {
        Long value = jdbc.queryForObject("""
                INSERT INTO number_sequences (seq_key, value) VALUES (?, ?)
                ON CONFLICT (seq_key) DO UPDATE SET value = number_sequences.value + 1
                RETURNING value
                """, Long.class, key, floor + 1);
        return value == null ? floor + 1 : value;
    }
}
