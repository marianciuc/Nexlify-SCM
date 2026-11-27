package com.marianciuc.nexifly.notification.service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.notification.config.NotificationProperties;
import com.marianciuc.nexifly.notification.domain.EmailOutboxEn;
import com.marianciuc.nexifly.notification.domain.EmailOutboxRepository;
import com.marianciuc.nexifly.notification.domain.NotificationEn;
import com.marianciuc.nexifly.notification.domain.NotificationRepository;
import com.marianciuc.nexifly.notification.domain.RecipientEn;
import com.marianciuc.nexifly.notification.email.EmailComposer;
import com.marianciuc.nexifly.notification.routing.NotificationIntent;
import com.marianciuc.nexifly.notification.web.NotificationPreferences;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Expands intents into users, applies preferences, stores in-app rows (unique per event + recipient) and queues
 * e-mails. Runs in the shared consumer group {@code notification} (one pod per event). The live STOMP push is not done
 * here: every pod reads the same events in its own group and pushes the stored rows to its own sessions
 * ({@code LiveFanoutConsumer}, ADR-017), so a user connected to any replica gets them.
 */
@Service
public class NotificationDispatcher {

    /** Result of one dispatch, for logs and tests. */
    public record Delivery(UUID userId, String category, boolean inApp, boolean email) {
    }

    private final RecipientService recipients;
    private final PreferencesService preferences;
    private final NotificationRepository notifications;
    private final EmailOutboxRepository emails;
    private final EmailComposer composer;
    private final Clock clock;
    private final boolean emailEnabled;

    public NotificationDispatcher(RecipientService recipients, PreferencesService preferences,
                                  NotificationRepository notifications, EmailOutboxRepository emails,
                                  EmailComposer composer, Clock clock, NotificationProperties properties) {
        this.recipients = recipients;
        this.preferences = preferences;
        this.notifications = notifications;
        this.emails = emails;
        this.composer = composer;
        this.clock = clock;
        this.emailEnabled = properties.emailEnabled();
    }

    @Transactional
    public List<Delivery> dispatch(UUID eventId, List<NotificationIntent> intents) {
        List<Delivery> out = new ArrayList<>();
        Set<UUID> served = new HashSet<>();
        Instant now = clock.instant();
        for (NotificationIntent intent : intents) {
            for (RecipientEn r : recipients.resolve(intent.companyId(), intent.roles())) {
                if (!served.add(r.getUserId())) {
                    continue; // one notification per person and event (buyer+seller in one company)
                }
                if (eventId != null && notifications.existsBySourceEventIdAndRecipientUserId(eventId, r.getUserId())) {
                    continue;
                }
                NotificationPreferences prefs = preferences.get(r.getUserId());
                boolean inApp = prefs.allows(intent.category(), "inApp");
                boolean email = emailEnabled && intent.email() && r.getEmail() != null
                        && prefs.allows(intent.category(), "email");
                if (!inApp && !email) {
                    continue;
                }
                UUID notificationId = null;
                if (inApp) {
                    NotificationEn n = store(eventId, intent, r, now);
                    notificationId = n.getId();
                }
                if (email) {
                    queueEmail(notificationId, intent, r.getEmail(), now);
                }
                out.add(new Delivery(r.getUserId(), intent.category(), inApp, email));
            }
        }
        return out;
    }

    private NotificationEn store(UUID eventId, NotificationIntent intent, RecipientEn r, Instant now) {
        NotificationEn n = new NotificationEn();
        n.setId(UUID.randomUUID());
        n.setRecipientUserId(r.getUserId());
        n.setRecipientCompanyId(r.getCompanyId());
        n.setType(intent.type());
        n.setCategory(intent.category());
        n.setTitle(EmailComposerSafe.truncate(intent.title(), 255));
        n.setMessage(intent.message() == null ? "" : intent.message());
        n.setReferenceId(EmailComposerSafe.truncate(intent.referenceId(), 128));
        n.setHref(intent.href());
        n.setSource(intent.source());
        n.setTemplate(intent.template());
        n.setSourceEventId(eventId);
        n.setCreatedAt(now);
        return notifications.save(n);
    }

    private void queueEmail(UUID notificationId, NotificationIntent intent, String to, Instant now) {
        EmailOutboxEn e = new EmailOutboxEn();
        e.setId(UUID.randomUUID());
        e.setNotificationId(notificationId);
        e.setToEmail(to);
        e.setSubject(composer.subject(intent.title()));
        e.setBody(composer.body(intent.title(), intent.message(), intent.href()));
        e.setStatus(EmailOutboxEn.PENDING);
        e.setNextAttemptAt(now);
        e.setCreatedAt(now);
        emails.save(e);
    }

    /** Small helper kept private to the package. */
    static final class EmailComposerSafe {
        private EmailComposerSafe() {
        }

        static String truncate(String s, int max) {
            return s == null || s.length() <= max ? s : s.substring(0, max);
        }
    }
}
