package com.marianciuc.nexifly.notification.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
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
import java.util.UUID;

import com.marianciuc.nexifly.notification.config.NotificationProperties;
import com.marianciuc.nexifly.notification.domain.EmailOutboxEn;
import com.marianciuc.nexifly.notification.domain.EmailOutboxRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** Due digest lines → one e-mail per recipient and template, lines marked sent. */
class EmailDigestJobTest {

    static final Instant NOW = Instant.parse("2026-11-27T11:00:30Z");
    final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    final EmailOutboxRepository outbox = mock(EmailOutboxRepository.class);
    final EmailComposer composer = new EmailComposer(new NotificationProperties("http://portal", null, true, null, null));
    final EmailDigestJob job = new EmailDigestJob(jdbc, outbox, composer, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    @SuppressWarnings("unchecked")
    void groupsDueLinesPerRecipientAndTemplate() {
        UUID ola = UUID.randomUUID();
        UUID ivan = UUID.randomUUID();
        List<EmailDigestJob.Item> due = List.of(
                new EmailDigestJob.Item(UUID.randomUUID(), ola, "ola@a.pl", "pl", "low-stock", "Niski stan: A",
                        "Dostępne: 1 szt.", "/supplier/inventory/stock"),
                new EmailDigestJob.Item(UUID.randomUUID(), ola, "ola@a.pl", "pl", "low-stock", "Niski stan: B",
                        "Dostępne: 2 szt.", "/supplier/inventory/stock"),
                new EmailDigestJob.Item(UUID.randomUUID(), ivan, "ivan@a.ru", "ru", "low-stock", "Низкий остаток: A",
                        "", "/supplier/inventory/stock"));
        when(jdbc.query(contains("FOR UPDATE SKIP LOCKED"), any(RowMapper.class), any(), eq(EmailDigestJob.BATCH)))
                .thenReturn((List) due);

        assertThat(job.digest()).isEqualTo(2);

        ArgumentCaptor<EmailOutboxEn> mails = ArgumentCaptor.forClass(EmailOutboxEn.class);
        verify(outbox, times(2)).save(mails.capture());
        EmailOutboxEn pl = mails.getAllValues().get(0);
        assertThat(pl.getToEmail()).isEqualTo("ola@a.pl");
        assertThat(pl.getSubject()).isEqualTo("[Nexlify] Podsumowanie powiadomień (2)");
        assertThat(pl.getBody()).contains("• Niski stan: A — Dostępne: 1 szt.", "• Niski stan: B",
                "http://portal/supplier/inventory/stock");
        assertThat(pl.getNextAttemptAt()).isEqualTo(NOW);
        EmailOutboxEn ru = mails.getAllValues().get(1);
        assertThat(ru.getSubject()).isEqualTo("[Nexlify] Сводка уведомлений (1)");
        assertThat(ru.getBody()).startsWith("Здравствуйте!").contains("• Низкий остаток: A\n");
        verify(jdbc).batchUpdate(eq("UPDATE email_digest_items SET sent_at = ? WHERE id = ?"), anyList());
    }

    @Test
    @SuppressWarnings("unchecked")
    void nothingDueDoesNothing() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(), anyInt())).thenReturn(List.of());
        job.run();
        verify(outbox, never()).save(any());
        verify(jdbc, never()).batchUpdate(any(String.class), anyList());
    }
}
