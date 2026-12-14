package com.marianciuc.nexifly.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.notification.domain.PreferencesEn;
import com.marianciuc.nexifly.notification.domain.PreferencesRepository;
import com.marianciuc.nexifly.notification.web.NotificationPreferences;
import com.marianciuc.nexifly.notification.web.NotificationPreferences.ChannelSetting;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

/** Channel preferences storage (T-NOT-02): defaults, normalisation on save, locked transactional e-mails. */
class PreferencesServiceTest {

    static final Instant NOW = Instant.parse("2026-11-26T10:00:00Z");
    final PreferencesRepository repository = mock(PreferencesRepository.class);
    final JsonMapper json = JsonMapper.builder().build();
    final PreferencesService service = new PreferencesService(repository, json, Clock.fixed(NOW, ZoneOffset.UTC));
    final UUID user = UUID.randomUUID();

    @Test
    void userWithoutStoredPreferencesGetsTheDefaults() {
        when(repository.findById(user)).thenReturn(Optional.empty());
        assertThat(service.get(user)).isEqualTo(NotificationPreferences.defaults());
    }

    @Test
    void unreadableJsonFallsBackToDefaults() {
        when(repository.findById(user)).thenReturn(Optional.of(stored("{not json")));
        assertThat(service.get(user)).isEqualTo(NotificationPreferences.defaults());
    }

    @Test
    void T_NOT_02_storedOptOutIsReadButLockedInvoiceEmailStaysOn() {
        String body = "{\"categories\":{\"rfq\":{\"email\":{\"enabled\":false}},"
                + "\"invoices\":{\"email\":{\"enabled\":false}}},\"sound\":false,\"dailyDigest\":true}";
        when(repository.findById(user)).thenReturn(Optional.of(stored(body)));
        NotificationPreferences p = service.get(user);
        assertThat(p.sound()).isFalse();
        assertThat(p.dailyDigest()).isTrue();
        assertThat(p.allows("rfq", "email")).isFalse();
        assertThat(p.allows("invoices", "email")).isTrue();
        assertThat(p.categories().get("invoices").get("email").locks()).isTrue();
    }

    @Test
    void saveOfNullCreatesARowWithTheDefaults() {
        when(repository.findById(user)).thenReturn(Optional.empty());
        NotificationPreferences saved = service.save(user, null);
        assertThat(saved).isEqualTo(NotificationPreferences.defaults().normalized());
        ArgumentCaptor<PreferencesEn> row = ArgumentCaptor.forClass(PreferencesEn.class);
        verify(repository).save(row.capture());
        assertThat(row.getValue().getUserId()).isEqualTo(user);
        assertThat(row.getValue().getUpdatedAt()).isEqualTo(NOW);
        assertThat(json.readValue(row.getValue().getBody(), NotificationPreferences.class)).isEqualTo(saved);
    }

    @Test
    void saveUpdatesTheExistingRowAndCannotUnlockTransactionalEmail() {
        PreferencesEn existing = stored("{}");
        when(repository.findById(user)).thenReturn(Optional.of(existing));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        NotificationPreferences input = new NotificationPreferences(Map.of(
                "risk", Map.of("email", new ChannelSetting(false, false)),
                "platform", Map.of("inApp", new ChannelSetting(true, null))), true, false);
        NotificationPreferences saved = service.save(user, input);
        assertThat(saved.allows("risk", "email")).isTrue();
        assertThat(saved.categories().get("risk").get("email").locks()).isTrue();
        assertThat(saved.allows("platform", "inApp")).isTrue();
        assertThat(saved.allows("platform", "email")).isFalse();
        assertThat(existing.getBody()).contains("\"platform\"");
        assertThat(existing.getUpdatedAt()).isEqualTo(NOW);
        verify(repository).save(existing);
    }

    private PreferencesEn stored(String body) {
        PreferencesEn p = new PreferencesEn();
        p.setUserId(user);
        p.setBody(body);
        p.setUpdatedAt(NOW.minusSeconds(60));
        return p;
    }
}
