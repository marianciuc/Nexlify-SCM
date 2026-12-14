package com.marianciuc.nexifly.notification.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EmailOutboxRepository extends JpaRepository<EmailOutboxEn, UUID> {

    /** Due e-mails, locked so that parallel pods never send the same row (note 12 §5). */
    @Query(value = """
            SELECT * FROM email_outbox
             WHERE status = 'PENDING' AND next_attempt_at <= :now
             ORDER BY next_attempt_at
             LIMIT :limit
             FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<EmailOutboxEn> lockDue(@Param("now") Instant now, @Param("limit") int limit);
}
