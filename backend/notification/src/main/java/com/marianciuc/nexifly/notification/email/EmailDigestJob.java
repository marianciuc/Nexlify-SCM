package com.marianciuc.nexifly.notification.email;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.scheduling.SkipLockedJob;
import com.marianciuc.nexifly.notification.domain.EmailOutboxEn;
import com.marianciuc.nexifly.notification.domain.EmailOutboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Digest e-mails (note 12 §2/§5: {@code low-stock} hourly, {@code rebalance-proposal} daily): every minute the due
 * lines of {@code email_digest_items} are claimed {@code FOR UPDATE SKIP LOCKED}, grouped per recipient and template
 * and turned into one {@code email_outbox} row each (sent by {@link EmailOutboxJob}).
 */
@Component
public class EmailDigestJob {

    static final int BATCH = 500;
    private static final Logger log = LoggerFactory.getLogger(EmailDigestJob.class);

    /** One claimed line. */
    record Item(UUID id, UUID userId, String toEmail, String locale, String template, String title, String line,
                String href) {
    }

    private final JdbcTemplate jdbc;
    private final EmailOutboxRepository outbox;
    private final EmailComposer composer;
    private final Clock clock;

    public EmailDigestJob(JdbcTemplate jdbc, EmailOutboxRepository outbox, EmailComposer composer, Clock clock) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.composer = composer;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${nexlify.notification.digest-poll-ms:60000}", initialDelay = 15000)
    @SkipLockedJob("email_digest_items rows claimed FOR UPDATE SKIP LOCKED, ADR-019 (1)")
    @Transactional
    public void run() {
        digest();
    }

    /** One pass; returns the number of digest e-mails queued. */
    int digest() {
        Instant now = clock.instant();
        List<Item> due = jdbc.query("""
                SELECT id, recipient_user_id, to_email, locale, template, title, line, href
                  FROM email_digest_items
                 WHERE sent_at IS NULL AND send_after <= ?
                 ORDER BY recipient_user_id, template, created_at
                 LIMIT ?
                 FOR UPDATE SKIP LOCKED
                """, (rs, i) -> new Item(rs.getObject("id", UUID.class), rs.getObject("recipient_user_id", UUID.class),
                rs.getString("to_email"), rs.getString("locale"), rs.getString("template"), rs.getString("title"),
                rs.getString("line"), rs.getString("href")), Timestamp.from(now), BATCH);
        if (due.isEmpty()) {
            return 0;
        }
        Map<String, List<Item>> groups = new LinkedHashMap<>();
        for (Item item : due) {
            groups.computeIfAbsent(item.userId() + "|" + item.template() + "|" + item.toEmail(),
                    k -> new ArrayList<>()).add(item);
        }
        for (List<Item> group : groups.values()) {
            Item first = group.getFirst();
            List<String[]> lines = group.stream().map(i -> new String[] {i.title(), i.line()}).toList();
            EmailOutboxEn e = new EmailOutboxEn();
            e.setId(UUID.randomUUID());
            e.setToEmail(first.toEmail());
            e.setSubject(composer.digestSubject(first.locale(), group.size()));
            e.setBody(composer.digestBody(first.locale(), lines, first.href()));
            e.setStatus(EmailOutboxEn.PENDING);
            e.setNextAttemptAt(now);
            e.setCreatedAt(now);
            outbox.save(e);
        }
        jdbc.batchUpdate("UPDATE email_digest_items SET sent_at = ? WHERE id = ?",
                due.stream().map(i -> new Object[] {Timestamp.from(now), i.id()}).toList());
        log.info("Digest: {} line(s) → {} e-mail(s)", due.size(), groups.size());
        return groups.size();
    }
}
