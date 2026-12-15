package com.marianciuc.nexifly.commons.observability;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Outbox backlog gauges (note 20 §3, alert A3): {@code outbox_pending} and {@code outbox_oldest_pending_age_seconds}
 * (= relay lag), {@code outbox_failed_rows} (parked events waiting for a replay, alert A3c). Read on scrape through the
 * partial indexes {@code ix_outbox_events_pending} and {@code ix_outbox_events_failed}; one query per
 * {@link #CACHE} however many gauges are read. A service without the table reports {@code NaN}.
 */
public class OutboxGauges implements MeterBinder {

    static final Duration CACHE = Duration.ofSeconds(5);
    private static final Logger log = LoggerFactory.getLogger(OutboxGauges.class);

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final AtomicReference<Snapshot> last = new AtomicReference<>();

    public OutboxGauges(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("outbox.pending", this, g -> g.snapshot().pending())
                .description("Outbox rows not yet published (status PENDING)").register(registry);
        Gauge.builder("outbox.oldest.pending.age", this, g -> g.snapshot().oldestAgeSeconds())
                .description("Age of the oldest PENDING outbox row (relay lag)").baseUnit("seconds")
                .register(registry);
        Gauge.builder("outbox.failed.rows", this, g -> g.snapshot().failed())
                .description("Outbox rows parked as FAILED, waiting for a replay").register(registry);
    }

    Snapshot snapshot() {
        Instant now = clock.instant();
        Snapshot s = last.get();
        if (s != null && s.at().plus(CACHE).isAfter(now)) {
            return s;
        }
        Snapshot fresh;
        try {
            fresh = jdbc.queryForObject("""
                    SELECT count(*) AS pending,
                           COALESCE(EXTRACT(EPOCH FROM (now() - min(created_at))), 0) AS age,
                           (SELECT count(*) FROM outbox_events WHERE status = 'FAILED') AS failed
                    FROM outbox_events WHERE status = 'PENDING'
                    """, (rs, i) -> new Snapshot(now, rs.getLong("pending"), rs.getDouble("age"),
                    rs.getLong("failed")));
        } catch (RuntimeException e) {
            log.debug("Outbox gauges unavailable: {}", e.getMessage());
            fresh = new Snapshot(now, Double.NaN, Double.NaN, Double.NaN);
        }
        last.set(fresh);
        return fresh;
    }

    record Snapshot(Instant at, double pending, double oldestAgeSeconds, double failed) {
    }
}
