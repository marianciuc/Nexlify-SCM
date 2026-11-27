package com.marianciuc.nexifly.inventory.moderation;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.catalog.OfferRepository;
import com.marianciuc.nexifly.inventory.catalog.OfferStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import com.marianciuc.nexifly.commons.scheduling.SkipLockedJob;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * PROVISIONAL TTL (vault 33 §3.1/§5, flow 47 §5): a provisional master product without a moderator decision after
 * {@code inventory.provisional-ttl-days} (30) — its ACTIVE offers go to PAUSED; the proposal stays in the moderation
 * queue (overdue). Rows are claimed with {@code FOR UPDATE SKIP LOCKED} so several instances never double-process.
 */
@Component
public class ProvisionalExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(ProvisionalExpiryJob.class);
    private static final int BATCH = 100;

    private final JdbcTemplate jdbc;
    private final OfferRepository offers;
    private final ModerationEvents events;
    private final Clock clock;

    public ProvisionalExpiryJob(JdbcTemplate jdbc, OfferRepository offers, ModerationEvents events, Clock clock) {
        this.jdbc = jdbc;
        this.offers = offers;
        this.events = events;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${inventory.moderation.provisional-expiry-delay-ms:600000}",
            initialDelayString = "${inventory.moderation.provisional-expiry-initial-delay-ms:60000}")
    @SkipLockedJob("master_products claimed FOR UPDATE OF m SKIP LOCKED, ADR-019 (1)")
    @Transactional
    public int expire() {
        Instant now = clock.instant();
        List<UUID> masters = jdbc.queryForList("""
                SELECT m.id FROM master_products m
                WHERE m.status = 'PROVISIONAL' AND m.provisional_until IS NOT NULL AND m.provisional_until < ?
                  AND EXISTS (SELECT 1 FROM offers o WHERE o.master_product_id = m.id AND o.status = 'ACTIVE')
                ORDER BY m.provisional_until
                LIMIT ?
                FOR UPDATE OF m SKIP LOCKED
                """, UUID.class, Timestamp.from(now), BATCH);
        int paused = 0;
        for (UUID masterId : masters) {
            for (Offer o : offers.findByMasterProductId(masterId)) {
                if (o.getStatus() == OfferStatus.ACTIVE) {
                    o.setStatus(OfferStatus.PAUSED);
                    o.setUpdatedAt(now);
                    events.offerUpserted(o);
                    paused++;
                }
            }
        }
        if (paused > 0) {
            log.info("Provisional TTL: paused {} offer(s) of {} product(s)", paused, masters.size());
        }
        return paused;
    }
}
