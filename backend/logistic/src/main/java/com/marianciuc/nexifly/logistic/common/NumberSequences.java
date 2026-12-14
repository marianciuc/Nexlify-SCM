package com.marianciuc.nexifly.logistic.common;

import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Gap-tolerant human numbers (`DST/2026/11/0087`, `TR-0412`, `CMR/2026/11/0412`) from {@code number_sequences}.
 * The platform keeps its original keys (numbers continue without a jump); a partner carrier counts under
 * {@code {carrierId}:{key}} from 1. Keys that reveal only total volume stay global ({@link #nextGlobal}).
 */
@Component
public class NumberSequences {

    private final JdbcTemplate jdbc;

    public NumberSequences(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Atomically increments the counter of {@code key} for the carrier, starting after {@code floor} on first use.
     * {@code floor} is the platform's historical offset; a partner counter always starts at 1.
     */
    public long next(CarrierScope scope, String key, long floor) {
        return increment(scope.isPlatform() ? key : scope.carrierId() + ":" + key, scope.isPlatform() ? floor : 0);
    }

    /** Counter shared by all carriers (SSCC serials must be globally unique; seal numbers expose only volume). */
    public long nextGlobal(String key, long floor) {
        return increment(key, floor);
    }

    private long increment(String seqKey, long floor) {
        Long value = jdbc.queryForObject("""
                INSERT INTO number_sequences (seq_key, value) VALUES (?, ?)
                ON CONFLICT (seq_key) DO UPDATE SET value = number_sequences.value + 1
                RETURNING value
                """, Long.class, seqKey, floor + 1);
        return value == null ? floor + 1 : value;
    }
}
