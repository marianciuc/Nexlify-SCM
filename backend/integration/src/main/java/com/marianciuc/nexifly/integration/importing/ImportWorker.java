package com.marianciuc.nexifly.integration.importing;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import com.marianciuc.nexifly.commons.scheduling.SkipLockedJob;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Takes the oldest unfinished job whose lease expired ({@code FOR UPDATE SKIP LOCKED}), so several pods can work
 * in parallel and a job abandoned by a dead pod is resumed (spec 24 §5, T-INT-04).
 */
@Component
@ConditionalOnProperty(name = "nexlify.integration.import.worker-enabled", havingValue = "true", matchIfMissing = true)
public class ImportWorker {

    private static final Logger log = LoggerFactory.getLogger(ImportWorker.class);
    private final JdbcTemplate jdbc;
    private final ImportProcessor processor;

    public ImportWorker(JdbcTemplate jdbc, ImportProcessor processor) {
        this.jdbc = jdbc;
        this.processor = processor;
    }

    @Scheduled(fixedDelayString = "${nexlify.integration.import.worker-interval-ms:1000}")
    @SkipLockedJob("import_jobs leased FOR UPDATE SKIP LOCKED, ADR-019 (1) import worker")
    public void tick() {
        for (int i = 0; i < 5; i++) {
            Long jobId = lease();
            if (jobId == null) {
                return;
            }
            try {
                processor.process(jobId);
            } catch (RuntimeException e) {
                log.error("Import job {} processing failed; it will be retried after the lease expires", jobId, e);
            }
        }
    }

    Long lease() {
        List<Long> ids = jdbc.queryForList("""
                UPDATE import_jobs SET lease_until = now() + interval '2 minutes'
                 WHERE id = (SELECT id FROM import_jobs
                              WHERE status IN ('RECEIVED', 'VALIDATING', 'APPLYING')
                                AND (lease_until IS NULL OR lease_until < now())
                              ORDER BY created_at
                              LIMIT 1
                              FOR UPDATE SKIP LOCKED)
                RETURNING id
                """, Long.class);
        return ids.isEmpty() ? null : ids.getFirst();
    }
}
