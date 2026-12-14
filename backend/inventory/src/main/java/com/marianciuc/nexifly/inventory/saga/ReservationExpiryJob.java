package com.marianciuc.nexifly.inventory.saga;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import com.marianciuc.nexifly.commons.scheduling.SkipLockedJob;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Releases soft reservations past {@code expires_at} (ADR-019; SKIP LOCKED makes it safe on many instances). */
@Component
@ConditionalOnProperty(name = "inventory.reservation.expiry-job-enabled", havingValue = "true", matchIfMissing = true)
public class ReservationExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(ReservationExpiryJob.class);
    private final ReservationService service;

    public ReservationExpiryJob(ReservationService service) {
        this.service = service;
    }

    @Scheduled(fixedDelayString = "${inventory.reservation.expiry-job-delay-ms:60000}", initialDelay = 30000)
    @SkipLockedJob("reservations claimed FOR UPDATE SKIP LOCKED (lockExpired), ADR-019 (1)")
    public void run() {
        int total = 0;
        int n;
        do {
            n = service.expireDue(100);
            total += n;
        } while (n == 100);
        if (total > 0) {
            log.info("Expired {} reservations", total);
        }
    }
}
