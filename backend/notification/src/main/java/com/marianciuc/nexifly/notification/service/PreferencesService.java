package com.marianciuc.nexifly.notification.service;

import java.time.Clock;
import java.util.UUID;

import com.marianciuc.nexifly.notification.domain.PreferencesEn;
import com.marianciuc.nexifly.notification.domain.PreferencesRepository;
import com.marianciuc.nexifly.notification.web.NotificationPreferences;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class PreferencesService {

    private static final Logger log = LoggerFactory.getLogger(PreferencesService.class);

    private final PreferencesRepository repository;
    private final JsonMapper json;
    private final Clock clock;

    public PreferencesService(PreferencesRepository repository, JsonMapper json, Clock clock) {
        this.repository = repository;
        this.json = json;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public NotificationPreferences get(UUID userId) {
        return repository.findById(userId).map(this::parse).orElseGet(NotificationPreferences::defaults);
    }

    @Transactional
    public NotificationPreferences save(UUID userId, NotificationPreferences input) {
        NotificationPreferences normalized = (input == null ? NotificationPreferences.defaults() : input).normalized();
        PreferencesEn row = repository.findById(userId).orElseGet(() -> {
            PreferencesEn p = new PreferencesEn();
            p.setUserId(userId);
            return p;
        });
        row.setBody(json.writeValueAsString(normalized));
        row.setUpdatedAt(clock.instant());
        repository.save(row);
        return normalized;
    }

    private NotificationPreferences parse(PreferencesEn row) {
        try {
            return json.readValue(row.getBody(), NotificationPreferences.class).normalized();
        } catch (RuntimeException e) {
            log.warn("Unreadable preferences of {}, using defaults: {}", row.getUserId(), e.getMessage());
            return NotificationPreferences.defaults();
        }
    }
}
