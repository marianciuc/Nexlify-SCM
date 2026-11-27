package com.marianciuc.nexifly.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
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
import com.marianciuc.nexifly.notification.routing.NotificationTemplates;
import com.marianciuc.nexifly.notification.web.NotificationPreferences;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

/** Edition-2 dispatch: per-recipient language, digest lines, KYB reminders and cross-company role broadcast. */
class NotificationDispatcherEditionTwoTest {

    static final UUID COMPANY = UUID.fromString("00000000-0000-0000-0000-000000000020");
    static final Instant NOW = Instant.parse("2026-11-27T10:20:00Z");
    final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    final NotificationProperties props = new NotificationProperties("http://portal", null, true, null, null);

    RecipientRepository recipientRepo = mock(RecipientRepository.class);
    PreferencesService preferences = mock(PreferencesService.class);
    NotificationRepository notifications = mock(NotificationRepository.class);
    EmailOutboxRepository emails = mock(EmailOutboxRepository.class);
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    NotificationDispatcher dispatcher;

    RecipientEn polish = recipient("COMPANY_ADMIN", "pl", "admin@agro.pl");
    RecipientEn english = recipient("COMPANY_ADMIN", "en", "admin@agro.com");
    RecipientEn russian = recipient("WAREHOUSE_OPERATOR", "ru", "sklad@agro.ru");

    @BeforeEach
    void setUp() {
        dispatcher = new NotificationDispatcher(new RecipientService(mock(JdbcTemplate.class), recipientRepo, clock),
                preferences, notifications, emails, new EmailComposer(props), clock, props,
                new NotificationTemplates(), new ScheduledEmails(jdbc));
        when(recipientRepo.findByCompanyIdAndActiveTrue(COMPANY)).thenReturn(List.of(polish, english, russian));
        when(preferences.get(any())).thenReturn(NotificationPreferences.defaults());
        when(notifications.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void textsAreRenderedInTheRecipientsLanguageInAppAndByEmail() {
        Map<String, String> p = Map.of("name", "AGRO-POL", "reason", "@reason.blocked.OTHER");
        dispatcher.dispatch(UUID.randomUUID(), List.of(intent(Set.of("COMPANY_ADMIN"), "company-status.blocked", p,
                null, List.of())));

        ArgumentCaptor<NotificationEn> rows = ArgumentCaptor.forClass(NotificationEn.class);
        verify(notifications, times(2)).save(rows.capture());
        assertThat(rows.getAllValues()).extracting(NotificationEn::getTitle)
                .containsExactly("Konto firmy zablokowane", "Company account blocked");
        assertThat(rows.getAllValues()).extracting(NotificationEn::getSource).containsExactly("Firma", "Company");
        assertThat(rows.getAllValues().get(1).getMessage()).contains("AGRO-POL", "platform decision");

        ArgumentCaptor<EmailOutboxEn> mails = ArgumentCaptor.forClass(EmailOutboxEn.class);
        verify(emails, times(2)).save(mails.capture());
        assertThat(mails.getAllValues().get(1).getSubject()).isEqualTo("[Nexlify] Company account blocked");
        assertThat(mails.getAllValues().get(1).getBody()).startsWith("Hello,").contains("http://portal/company/verification");
        assertThat(mails.getAllValues().get(0).getBody()).startsWith("Dzień dobry,");
    }

    @Test
    void digestIntentsAddADigestLineInsteadOfAnEmail() {
        dispatcher.dispatch(UUID.randomUUID(), List.of(intent(Set.of("WAREHOUSE_OPERATOR"), "low-stock",
                Map.of("sku", "FS-1", "available", "4", "reorderPoint", "10"), NotificationIntent.HOURLY, List.of())));

        verify(emails, never()).save(any());
        verify(notifications, times(1)).save(any());
        verify(jdbc).update(contains("INSERT INTO email_digest_items"), any(), eq(russian.getUserId()),
                eq("sklad@agro.ru"), eq("ru"), eq("tpl"), eq("Низкий остаток: FS-1"), any(), eq("/company/verification"),
                eq(Timestamp.from(Instant.parse("2026-11-27T11:00:00Z"))), eq(Timestamp.from(NOW)));
    }

    @Test
    void remindersAreQueuedForLaterButPastOnesAreDropped() {
        Instant in7 = NOW.plusSeconds(7 * 86400);
        dispatcher.dispatch(UUID.randomUUID(), List.of(intent(Set.of("WAREHOUSE_OPERATOR"), "kyb-reverify",
                Map.of("reason", "@reason.reverify.PERIODIC", "due", "11.12.2026"), null,
                List.of(NOW.minusSeconds(60), in7))));

        ArgumentCaptor<EmailOutboxEn> mails = ArgumentCaptor.forClass(EmailOutboxEn.class);
        verify(emails, times(2)).save(mails.capture());
        assertThat(mails.getAllValues()).extracting(EmailOutboxEn::getNextAttemptAt).containsExactly(NOW, in7);
        assertThat(mails.getAllValues()).allSatisfy(m -> assertThat(m.getBody()).startsWith("Здравствуйте!"));
    }

    @Test
    void cancellingRemindersDeletesFuturePendingKybMailsOfTheCompany() {
        when(jdbc.update(contains("DELETE FROM email_outbox"), eq(COMPANY), eq("kyb-reverify"), any())).thenReturn(2);
        assertThat(dispatcher.cancelReverificationReminders(COMPANY)).isEqualTo(2);
        assertThat(dispatcher.cancelReverificationReminders(null)).isZero();
    }

    @Test
    void anyCompanyResolvesTheRoleAcrossCompaniesWithoutFallback() {
        RecipientEn seller = recipient("SALES_MANAGER,COMPANY_ADMIN", "pl", "s@a.pl");
        RecipientEn lookalike = recipient("SALES_MANAGER_ASSISTANT", "pl", "x@a.pl");
        when(recipientRepo.findByActiveTrueAndRolesContaining("SALES_MANAGER")).thenReturn(List.of(seller, lookalike));
        var out = dispatcher.dispatch(UUID.randomUUID(), List.of(new NotificationIntent(NotificationIntent.ANY_COMPANY,
                Set.of("SALES_MANAGER"), "RFQ", "rfq", "T", "M", null, "/supplier/bids", "@source.tenders",
                "rfq-invitation", true)));
        assertThat(out).extracting(NotificationDispatcher.Delivery::userId).containsExactly(seller.getUserId());
        verify(recipientRepo, never()).findByCompanyIdAndActiveTrue(any());
    }

    private static NotificationIntent intent(Set<String> roles, String textKey, Map<String, String> params,
                                             String digest, List<Instant> remindAt) {
        return new NotificationIntent(COMPANY, roles, "ALERT", "risk", "PL title", "PL message", null,
                "/company/verification", "@source.company", "tpl", true, textKey, params, digest, remindAt);
    }

    private static RecipientEn recipient(String roles, String locale, String email) {
        RecipientEn r = new RecipientEn();
        r.setUserId(UUID.randomUUID());
        r.setCompanyId(COMPANY);
        r.setRoles(roles);
        r.setLocale(locale);
        r.setEmail(email);
        return r;
    }
}
