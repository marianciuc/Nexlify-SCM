package com.marianciuc.nexifly.notification.service;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.marianciuc.nexifly.notification.routing.NotificationIntent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * E-mails that are not sent right away (note 12 §2/§5): digest lines ({@code low-stock} hourly,
 * {@code rebalance-proposal} daily at 17:00, collected by {@code EmailDigestJob}) and cancelling the queued KYB
 * re-verification reminders once the company is verified or blocked.
 */
@Service
public class ScheduledEmails {

    static final ZoneId WARSAW = ZoneId.of("Europe/Warsaw");
    static final int DAILY_HOUR = 17;

    private final JdbcTemplate jdbc;

    public ScheduledEmails(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** End of the digest window that {@code now} falls into. */
    static Instant sendAfter(String digest, Instant now) {
        if (NotificationIntent.DAILY.equals(digest)) {
            ZonedDateTime local = now.atZone(WARSAW);
            ZonedDateTime today = local.truncatedTo(ChronoUnit.DAYS).withHour(DAILY_HOUR);
            return (local.isBefore(today) ? today : today.plusDays(1)).toInstant();
        }
        return now.truncatedTo(ChronoUnit.HOURS).plus(1, ChronoUnit.HOURS);
    }

    public void addDigestLine(UUID userId, String toEmail, String locale, String template, String title, String line,
                              String href, String digest, Instant now) {
        jdbc.update("""
                INSERT INTO email_digest_items (id, recipient_user_id, to_email, locale, template, title, line, href,
                                                send_after, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), userId, toEmail, locale, template, title, line, href,
                Timestamp.from(sendAfter(digest, now)), Timestamp.from(now));
    }

    /** Drops the still-pending future e-mails of {@code template} for the users of {@code companyId}. */
    public int cancelPending(UUID companyId, String template, Instant now) {
        if (companyId == null) {
            return 0;
        }
        return jdbc.update("""
                DELETE FROM email_outbox e
                 USING notifications n
                 WHERE e.notification_id = n.id
                   AND n.recipient_company_id = ?
                   AND n.template = ?
                   AND e.status = 'PENDING'
                   AND e.next_attempt_at > ?
                """, companyId, template, Timestamp.from(now));
    }
}
