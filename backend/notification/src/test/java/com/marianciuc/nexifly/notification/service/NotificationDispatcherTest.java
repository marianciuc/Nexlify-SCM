package com.marianciuc.nexifly.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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
import com.marianciuc.nexifly.notification.domain.RecipientRepository;
import com.marianciuc.nexifly.notification.email.EmailComposer;
import com.marianciuc.nexifly.notification.routing.NotificationIntent;
import com.marianciuc.nexifly.notification.web.NotificationPreferences;
import com.marianciuc.nexifly.notification.web.NotificationPreferences.ChannelSetting;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/** Recipient expansion, preferences (T-NOT-02 incl. locked channels) and idempotency of the dispatcher. */
class NotificationDispatcherTest {

    static final UUID COMPANY = UUID.fromString("00000000-0000-0000-0000-000000000010");
    final Clock clock = Clock.fixed(Instant.parse("2026-11-26T10:00:00Z"), ZoneOffset.UTC);
    final NotificationProperties props = new NotificationProperties("http://portal", null, true, null, null);

    RecipientRepository recipientRepo = mock(RecipientRepository.class);
    PreferencesService preferences = mock(PreferencesService.class);
    NotificationRepository notifications = mock(NotificationRepository.class);
    EmailOutboxRepository emails = mock(EmailOutboxRepository.class);
    NotificationDispatcher dispatcher;

    RecipientEn purchaser = recipient("PURCHASER", "kupiec@example.com");
    RecipientEn finance = recipient("COMPANY_FINANCE", "fin@example.com");

    @BeforeEach
    void setUp() {
        RecipientService recipients = new RecipientService(mock(JdbcTemplate.class), recipientRepo, clock);
        dispatcher = new NotificationDispatcher(recipients, preferences, notifications, emails,
                new EmailComposer(props), clock, props, new com.marianciuc.nexifly.notification.routing.NotificationTemplates(),
                new ScheduledEmails(mock(JdbcTemplate.class)));
        when(recipientRepo.findByCompanyIdAndActiveTrue(COMPANY)).thenReturn(List.of(purchaser, finance));
        when(preferences.get(any())).thenReturn(NotificationPreferences.defaults());
        when(notifications.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void onlyUsersWithTheRolesAreNotified() {
        var out = dispatcher.dispatch(UUID.randomUUID(), List.of(intent(Set.of("PURCHASER"), "orders", true)));
        assertThat(out).extracting(NotificationDispatcher.Delivery::userId).containsExactly(purchaser.getUserId());
        verify(notifications, times(1)).save(any(NotificationEn.class));
        verify(emails, times(1)).save(any(EmailOutboxEn.class));
        // no live push here: LiveFanoutConsumer pushes on every pod (ADR-017)
    }

    @Test
    void fallsBackToTheWholeCompanyWhenNobodyHasTheRole() {
        var out = dispatcher.dispatch(UUID.randomUUID(), List.of(intent(Set.of("SALES_MANAGER"), "orders", false)));
        assertThat(out).hasSize(2).noneMatch(NotificationDispatcher.Delivery::email);
        verify(emails, never()).save(any());
    }

    @Test
    void disabledEmailIsRespectedButLockedInvoiceEmailIsNot() {
        NotificationPreferences optedOut = new NotificationPreferences(Map.of(
                "rfq", Map.of("inApp", new ChannelSetting(true, null), "email", new ChannelSetting(false, null)),
                "invoices", Map.of("inApp", new ChannelSetting(true, null), "email", new ChannelSetting(false, null))),
                true, false).normalized();
        when(preferences.get(purchaser.getUserId())).thenReturn(optedOut);

        var rfq = dispatcher.dispatch(UUID.randomUUID(), List.of(intent(Set.of("PURCHASER"), "rfq", true)));
        assertThat(rfq).singleElement().matches(d -> d.inApp() && !d.email());

        var invoice = dispatcher.dispatch(UUID.randomUUID(), List.of(intent(Set.of("PURCHASER"), "invoices", true)));
        assertThat(invoice).singleElement().matches(d -> d.inApp() && d.email());
    }

    @Test
    void sameUserGetsOneNotificationPerEventAndRedeliveryIsSkipped() {
        UUID eventId = UUID.randomUUID();
        var both = dispatcher.dispatch(eventId, List.of(intent(Set.of(), "orders", false),
                intent(Set.of(), "orders", false)));
        assertThat(both).hasSize(2);

        when(notifications.existsBySourceEventIdAndRecipientUserId(eq(eventId), any())).thenReturn(true);
        assertThat(dispatcher.dispatch(eventId, List.of(intent(Set.of(), "orders", false)))).isEmpty();
    }

    @Test
    void emailBodyHasPortalLinkAndNoControlCharacters() {
        EmailComposer composer = new EmailComposer(props);
        assertThat(composer.subject("Faktura\r\nBcc: x@y")).isEqualTo("[Nexlify] Faktura Bcc: x@y");
        assertThat(composer.body("T", "M", "/buyer/invoices")).contains("http://portal/buyer/invoices");
    }

    private static NotificationIntent intent(Set<String> roles, String category, boolean email) {
        return new NotificationIntent(COMPANY, roles, "ORDER", category, "Tytuł", "Treść", "ZAM/1", "/buyer/orders",
                "Zakupy", "order-status", email);
    }

    private static RecipientEn recipient(String role, String email) {
        RecipientEn r = new RecipientEn();
        r.setUserId(UUID.randomUUID());
        r.setCompanyId(COMPANY);
        r.setRoles(role);
        r.setEmail(email);
        return r;
    }
}
