package com.marianciuc.nexifly.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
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
import com.marianciuc.nexifly.notification.web.NotificationPreferences.ChannelSetting;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Channel decisions of the dispatcher (T-NOT-02): master e-mail switch, recipients without e-mail, both channels
 * off, e-mail-only delivery, the queued outbox row and stored-row truncation.
 */
class NotificationDispatcherBranchesTest {

    static final UUID COMPANY = UUID.randomUUID();
    static final Instant NOW = Instant.parse("2026-11-26T10:00:00Z");
    final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    final RecipientService recipients = mock(RecipientService.class);
    final PreferencesService preferences = mock(PreferencesService.class);
    final NotificationRepository notifications = mock(NotificationRepository.class);
    final EmailOutboxRepository emails = mock(EmailOutboxRepository.class);
    final RecipientEn user = recipient("jan@example.pl");

    @BeforeEach
    void setUp() {
        when(recipients.resolve(any(), any())).thenReturn(List.of(user));
        when(preferences.get(any())).thenReturn(NotificationPreferences.defaults());
        when(notifications.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void masterSwitchOffSendsNoEmailEvenForLockedCategories() {
        var out = dispatcher(false).dispatch(UUID.randomUUID(), List.of(intent("invoices", true, "T", "M")));
        assertThat(out).singleElement().matches(d -> d.inApp() && !d.email());
        verify(emails, never()).save(any());
    }

    @Test
    void recipientWithoutEmailGetsInAppOnly() {
        user.setEmail(null);
        var out = dispatcher(true).dispatch(UUID.randomUUID(), List.of(intent("orders", true, "T", "M")));
        assertThat(out).singleElement().matches(d -> d.inApp() && !d.email());
        verify(emails, never()).save(any());
    }

    @Test
    void bothChannelsOffMeansNoDelivery() {
        // "platform" is off for in-app and e-mail by default
        var out = dispatcher(true).dispatch(UUID.randomUUID(), List.of(intent("platform", true, "T", "M")));
        assertThat(out).isEmpty();
        verify(notifications, never()).save(any());
        verify(emails, never()).save(any());
    }

    @Test
    void emailOnlyDeliveryQueuesAnOutboxRowWithoutNotificationId() {
        NotificationPreferences emailOnly = new NotificationPreferences(Map.of(
                "orders", Map.of("inApp", new ChannelSetting(false, null), "email", new ChannelSetting(true, null))),
                true, false).normalized();
        when(preferences.get(user.getUserId())).thenReturn(emailOnly);

        var out = dispatcher(true).dispatch(null, List.of(intent("orders", true, "Zamówienie", "Wysłane")));

        assertThat(out).singleElement().matches(d -> !d.inApp() && d.email());
        verify(notifications, never()).save(any());
        // no event id: the redelivery check is skipped
        verify(notifications, never()).existsBySourceEventIdAndRecipientUserId(any(), any());
        ArgumentCaptor<EmailOutboxEn> mail = ArgumentCaptor.forClass(EmailOutboxEn.class);
        verify(emails).save(mail.capture());
        EmailOutboxEn e = mail.getValue();
        assertThat(e.getNotificationId()).isNull();
        assertThat(e.getToEmail()).isEqualTo("jan@example.pl");
        assertThat(e.getStatus()).isEqualTo(EmailOutboxEn.PENDING);
        assertThat(e.getNextAttemptAt()).isEqualTo(NOW);
        assertThat(e.getSubject()).contains("Zamówienie");
        assertThat(e.getBody()).contains("Wysłane");
    }

    @Test
    void storedRowIsTruncatedAndLinkedToTheQueuedEmail() {
        UUID eventId = UUID.randomUUID();
        String longTitle = "x".repeat(300);
        NotificationIntent intent = new NotificationIntent(COMPANY, Set.of(), "ORDER", "orders", longTitle, null,
                "R".repeat(200), "/buyer/orders", "Zakupy", "order-status", true);

        dispatcher(true).dispatch(eventId, List.of(intent));

        ArgumentCaptor<NotificationEn> row = ArgumentCaptor.forClass(NotificationEn.class);
        verify(notifications).save(row.capture());
        NotificationEn n = row.getValue();
        assertThat(n.getTitle()).hasSize(255);
        assertThat(n.getMessage()).isEmpty();
        assertThat(n.getReferenceId()).hasSize(128);
        assertThat(n.getSourceEventId()).isEqualTo(eventId);
        assertThat(n.getRecipientCompanyId()).isEqualTo(COMPANY);
        assertThat(n.getCreatedAt()).isEqualTo(NOW);
        assertThat(n.getTemplate()).isEqualTo("order-status");
        ArgumentCaptor<EmailOutboxEn> mail = ArgumentCaptor.forClass(EmailOutboxEn.class);
        verify(emails).save(mail.capture());
        assertThat(mail.getValue().getNotificationId()).isEqualTo(n.getId());
    }

    @Test
    void truncateKeepsShortAndNullValues() {
        assertThat(NotificationDispatcher.EmailComposerSafe.truncate(null, 5)).isNull();
        assertThat(NotificationDispatcher.EmailComposerSafe.truncate("abc", 5)).isEqualTo("abc");
        assertThat(NotificationDispatcher.EmailComposerSafe.truncate("abcdef", 5)).isEqualTo("abcde");
    }

    private NotificationDispatcher dispatcher(boolean emailEnabled) {
        NotificationProperties props = new NotificationProperties("http://portal", null, emailEnabled, null, null);
        return new NotificationDispatcher(recipients, preferences, notifications, emails, new EmailComposer(props),
                clock, props, new com.marianciuc.nexifly.notification.routing.NotificationTemplates(),
                new ScheduledEmails(org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class)));
    }

    private static NotificationIntent intent(String category, boolean email, String title, String message) {
        return new NotificationIntent(COMPANY, Set.of(), "ORDER", category, title, message, "ZAM/1", "/buyer/orders",
                "Zakupy", "order-status", email);
    }

    private static RecipientEn recipient(String email) {
        RecipientEn r = new RecipientEn();
        r.setUserId(UUID.randomUUID());
        r.setCompanyId(COMPANY);
        r.setRoles("PURCHASER");
        r.setEmail(email);
        return r;
    }
}
