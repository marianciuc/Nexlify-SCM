package com.marianciuc.nexifly.notification.service;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.notification.domain.RecipientEn;
import com.marianciuc.nexifly.notification.domain.RecipientRepository;
import com.marianciuc.nexifly.notification.routing.NotificationIntent;
import com.marianciuc.nexifly.notification.routing.NotificationTemplates;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Recipient projection (note 12 §2 "Определение получателей"): fed by {@code user-events} and by every
 * authenticated REST/STOMP call, so a user who logged in once receives company/role notifications.
 */
@Service
public class RecipientService {

    private final JdbcTemplate jdbc;
    private final RecipientRepository recipients;
    private final Clock clock;

    public RecipientService(JdbcTemplate jdbc, RecipientRepository recipients, Clock clock) {
        this.jdbc = jdbc;
        this.recipients = recipients;
        this.clock = clock;
    }

    /** Upsert from the caller's identity. A blank e-mail never overwrites a known one. */
    public void touch(UUID userId, UUID companyId, Collection<String> roles, String email) {
        if (userId == null) {
            return;
        }
        String roleCsv = roles == null ? "" : roles.stream().map(String::trim).filter(r -> !r.isEmpty())
                .map(r -> r.startsWith("ROLE_") ? r.substring(5) : r).sorted().collect(Collectors.joining(","));
        String mail = email == null || email.isBlank() ? null : email.trim().toLowerCase();
        jdbc.update("""
                INSERT INTO recipients (user_id, company_id, email, roles, active, last_seen_at)
                VALUES (?, ?, ?, ?, TRUE, ?)
                ON CONFLICT (user_id) DO UPDATE SET
                    company_id   = COALESCE(EXCLUDED.company_id, recipients.company_id),
                    email        = COALESCE(EXCLUDED.email, recipients.email),
                    roles        = CASE WHEN EXCLUDED.roles = '' THEN recipients.roles ELSE EXCLUDED.roles END,
                    last_seen_at = EXCLUDED.last_seen_at
                """, userId, companyId, mail, roleCsv, Timestamp.from(clock.instant()));
    }

    /** Projection from {@code user-events} (authoritative: also sets {@code active}). */
    public void upsertFromEvent(UUID userId, UUID companyId, Collection<String> roles, String email, boolean active) {
        touch(userId, companyId, roles, email);
        jdbc.update("UPDATE recipients SET active = ? WHERE user_id = ?", active, userId);
    }

    /**
     * Language of notification texts and e-mails ({@code pl}/{@code en}/{@code ru}), from the {@code Accept-Language}
     * header of the STOMP CONNECT (the SPA sends its UI language). Unknown languages are ignored.
     */
    public void updateLocale(UUID userId, String acceptLanguage) {
        if (userId == null || acceptLanguage == null || acceptLanguage.isBlank()) {
            return;
        }
        String lang = acceptLanguage.split(",")[0].split(";")[0].trim().toLowerCase(Locale.ROOT).split("[-_]")[0];
        if (!NotificationTemplates.LOCALES.contains(lang)) {
            return; // not one of pl/en/ru
        }
        String locale = NotificationTemplates.normalize(lang);
        jdbc.update("UPDATE recipients SET locale = ? WHERE user_id = ? AND locale <> ?", locale, userId, locale);
    }

    /**
     * Users of {@code companyId} having any of {@code roles}; when nobody in the company has these roles (projection
     * still incomplete), all active users of the company. Empty roles = everybody in the company.
     * {@link NotificationIntent#ANY_COMPANY}: the users of every company having one of the roles (no fallback).
     */
    public List<RecipientEn> resolve(UUID companyId, Set<String> roles) {
        if (companyId == null) {
            return List.of();
        }
        if (NotificationIntent.ANY_COMPANY.equals(companyId)) {
            if (roles == null || roles.isEmpty()) {
                return List.of();
            }
            Map<UUID, RecipientEn> byUser = new LinkedHashMap<>();
            roles.stream().sorted().forEach(role -> recipients.findByActiveTrueAndRolesContaining(role).stream()
                    .filter(r -> r.roleSet().contains(role))
                    .forEach(r -> byUser.putIfAbsent(r.getUserId(), r)));
            return List.copyOf(byUser.values());
        }
        List<RecipientEn> all = recipients.findByCompanyIdAndActiveTrue(companyId);
        if (roles == null || roles.isEmpty()) {
            return all;
        }
        List<RecipientEn> matching = all.stream()
                .filter(r -> r.roleSet().stream().anyMatch(roles::contains))
                .toList();
        return matching.isEmpty() ? all : matching;
    }
}
