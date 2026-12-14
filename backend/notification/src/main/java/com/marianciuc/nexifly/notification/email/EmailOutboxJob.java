package com.marianciuc.nexifly.notification.email;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.marianciuc.nexifly.notification.config.NotificationProperties;
import com.marianciuc.nexifly.notification.domain.EmailOutboxEn;
import com.marianciuc.nexifly.notification.domain.EmailOutboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import com.marianciuc.nexifly.commons.scheduling.SkipLockedJob;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sends queued e-mails every 10 s (note 12 §5): rows are locked with {@code FOR UPDATE SKIP LOCKED}; failures back off
 * 1 → 5 → 30 min and become {@code FAILED} after 5 attempts.
 */
@Component
public class EmailOutboxJob {

    static final int MAX_ATTEMPTS = 5;
    private static final Logger log = LoggerFactory.getLogger(EmailOutboxJob.class);

    private final EmailOutboxRepository repository;
    private final JavaMailSender mailSender;
    private final Clock clock;
    private final String from;

    public EmailOutboxJob(EmailOutboxRepository repository, JavaMailSender mailSender, Clock clock,
                          NotificationProperties properties) {
        this.repository = repository;
        this.mailSender = mailSender;
        this.clock = clock;
        this.from = properties.mailFrom();
    }

    @Scheduled(fixedDelayString = "${nexlify.notification.email-poll-ms:10000}", initialDelay = 5000)
    @SkipLockedJob("email_outbox rows claimed FOR UPDATE SKIP LOCKED (lockDue), ADR-019 (1)")
    @Transactional
    public void run() {
        Instant now = clock.instant();
        List<EmailOutboxEn> due = repository.lockDue(now, 50);
        for (EmailOutboxEn mail : due) {
            try {
                SimpleMailMessage msg = new SimpleMailMessage();
                msg.setFrom(from);
                msg.setTo(mail.getToEmail());
                msg.setSubject(mail.getSubject());
                msg.setText(mail.getBody());
                mailSender.send(msg);
                mail.setStatus(EmailOutboxEn.SENT);
                mail.setSentAt(now);
                mail.setLastError(null);
            } catch (MailException | IllegalArgumentException e) {
                failed(mail, now, e.getMessage());
            }
            mail.setAttempts(mail.getAttempts() + 1);
        }
    }

    static Duration backoff(int attemptsSoFar) {
        return switch (attemptsSoFar) {
            case 0 -> Duration.ofMinutes(1);
            case 1 -> Duration.ofMinutes(5);
            default -> Duration.ofMinutes(30);
        };
    }

    private void failed(EmailOutboxEn mail, Instant now, String error) {
        String msg = error == null ? "unknown" : error;
        mail.setLastError(msg.length() > 500 ? msg.substring(0, 500) : msg);
        if (mail.getAttempts() + 1 >= MAX_ATTEMPTS) {
            mail.setStatus(EmailOutboxEn.FAILED);
            log.error("E-mail {} to {} failed permanently: {}", mail.getId(), mail.getToEmail(), msg);
        } else {
            mail.setNextAttemptAt(now.plus(backoff(mail.getAttempts())));
            log.warn("E-mail {} failed (attempt {}), retry later: {}", mail.getId(), mail.getAttempts() + 1, msg);
        }
    }
}
