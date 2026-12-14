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
import com.marianciuc.nexifly.notification.routing.NotificationTemplates;
import com.marianciuc.nexifly.notification.web.NotificationPreferences;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Expands intents into users, applies preferences, stores in-app rows (unique per event + recipient) and queues
 * e-mails. Edition-2 intents ({@code textKey}) are rendered in the recipient's locale (pl/en/ru); digest intents add a
 * digest line instead of an e-mail; {@code remindAt} queues the same e-mail again for later. Runs in the shared consumer group {@code notification} (one pod per event). The live STOMP push is not done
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
    private final NotificationTemplates templates;
    private final ScheduledEmails scheduled;

    public NotificationDispatcher(RecipientService recipients, PreferencesService preferences,
                                  NotificationRepository notifications, EmailOutboxRepository emails,
                                  EmailComposer composer, Clock clock, NotificationProperties properties,
                                  NotificationTemplates templates, ScheduledEmails scheduled) {
        this.recipients = recipients;
        this.preferences = preferences;
        this.notifications = notifications;
        this.emails = emails;
        this.composer = composer;
        this.clock = clock;
        this.emailEnabled = properties.emailEnabled();
        this.templates = templates;
        this.scheduled = scheduled;
    }

    /** The texts of one intent in one language. */
    record Texts(String locale, String title, String message, String source) {
    }

    Texts texts(NotificationIntent intent, String recipientLocale) {
        String locale = NotificationTemplates.normalize(recipientLocale);
        if (intent.textKey() == null) {
            return new Texts(locale, intent.title(), intent.message(), templates.text(intent.source(), locale));
        }
        return new Texts(locale, templates.title(intent.textKey(), locale, intent.params()),
                templates.message(intent.textKey(), locale, intent.params()), templates.text(intent.source(), locale));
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
                Texts t = texts(intent, r.getLocale());
                UUID notificationId = null;
                if (inApp) {
                    NotificationEn n = store(eventId, intent, t, r, now);
                    notificationId = n.getId();
                }
                if (email && intent.digest() != null) {
                    scheduled.addDigestLine(r.getUserId(), r.getEmail(), t.locale(), intent.template(), t.title(),
                            t.message(), intent.href(), intent.digest(), now);
                } else if (email) {
                    queueEmail(notificationId, t, intent.href(), r.getEmail(), now);
                    for (Instant at : intent.remindAt()) {
                        if (at.isAfter(now)) {
                            queueEmail(notificationId, t, intent.href(), r.getEmail(), at);
                        }
                    }
                }
                out.add(new Delivery(r.getUserId(), intent.category(), inApp, email));
            }
        }
        return out;
    }

    private NotificationEn store(UUID eventId, NotificationIntent intent, Texts t, RecipientEn r, Instant now) {
        NotificationEn n = new NotificationEn();
        n.setId(UUID.randomUUID());
        n.setRecipientUserId(r.getUserId());
        n.setRecipientCompanyId(r.getCompanyId());
        n.setType(intent.type());
        n.setCategory(intent.category());
        n.setTitle(EmailComposerSafe.truncate(t.title(), 255));
        n.setMessage(t.message() == null ? "" : t.message());
        n.setReferenceId(EmailComposerSafe.truncate(intent.referenceId(), 128));
        n.setHref(intent.href());
        n.setSource(EmailComposerSafe.truncate(t.source(), 64));
        n.setTemplate(intent.template());
        n.setSourceEventId(eventId);
        n.setCreatedAt(now);
        return notifications.save(n);
    }

    private void queueEmail(UUID notificationId, Texts t, String href, String to, Instant at) {
        EmailOutboxEn e = new EmailOutboxEn();
        e.setId(UUID.randomUUID());
        e.setNotificationId(notificationId);
        e.setToEmail(to);
        e.setSubject(composer.subject(t.title()));
        e.setBody(composer.body(t.title(), t.message(), href, t.locale()));
        e.setStatus(EmailOutboxEn.PENDING);
        e.setNextAttemptAt(at);
        e.setCreatedAt(clock.instant());
        emails.save(e);
    }

    /** {@code CompanyVerified}/{@code CompanyBlocked}: the KYB re-verification reminders are no longer needed. */
    @Transactional
    public int cancelReverificationReminders(UUID companyId) {
        return scheduled.cancelPending(companyId, "kyb-reverify", clock.instant());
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
