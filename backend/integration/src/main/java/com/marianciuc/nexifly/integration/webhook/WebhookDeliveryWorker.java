package com.marianciuc.nexifly.integration.webhook;

import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import com.marianciuc.nexifly.commons.scheduling.SkipLockedJob;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Sends due deliveries; claims them with {@code FOR UPDATE SKIP LOCKED} so pods never double-send. */
@Component
@ConditionalOnProperty(name = "nexlify.integration.webhooks.worker-enabled", havingValue = "true", matchIfMissing = true)
public class WebhookDeliveryWorker {

    private static final Logger log = LoggerFactory.getLogger(WebhookDeliveryWorker.class);
    private final JdbcTemplate jdbc;
    private final WebhookDispatcher dispatcher;

    public WebhookDeliveryWorker(JdbcTemplate jdbc, WebhookDispatcher dispatcher) {
        this.jdbc = jdbc;
        this.dispatcher = dispatcher;
    }

    @Scheduled(fixedDelayString = "${nexlify.integration.webhooks.dispatch-interval-ms:5000}")
    @SkipLockedJob("webhook_deliveries claimed FOR UPDATE SKIP LOCKED + 2 min lease, ADR-019 (1)")
    public void tick() {
        // Push the claimed rows 2 minutes ahead: a crashed pod's claim simply expires.
        List<UUID> due = jdbc.queryForList("""
                UPDATE webhook_deliveries SET next_attempt_at = now() + interval '2 minutes'
                 WHERE id IN (SELECT id FROM webhook_deliveries
                               WHERE status IN ('PENDING', 'RETRYING') AND next_attempt_at <= now()
                               ORDER BY next_attempt_at
                               LIMIT 20
                               FOR UPDATE SKIP LOCKED)
                RETURNING id
                """, UUID.class);
        for (UUID id : due) {
            try {
                dispatcher.attempt(id);
            } catch (RuntimeException e) {
                log.error("Webhook delivery {} failed unexpectedly", id, e);
            }
        }
    }
}
