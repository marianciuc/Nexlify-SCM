package com.marianciuc.nexifly.users.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CorrelationId;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * {@code KeycloakOrphanCleanup} (note 32 §3.1, BL-04): every 10 minutes, one replica (ShedLock) deletes Keycloak
 * users that have no Nexlify account - e.g. a Keycloak user created for a registration / invitation whose database
 * transaction failed, and whose compensating delete failed too. users is the source of truth (ADR-005).
 *
 * <p>A Keycloak user is kept when its e-mail / username or its {@code nexlify_user_id} attribute matches a row of
 * {@code users} (soft-deleted rows included - {@link KeycloakSync} only disables those), when it is a service account,
 * or when it is younger than the grace period (an in-flight registration). If more orphans than
 * {@code max-deletions} are found, nothing is deleted and an ERROR is logged: that smells like a wrong database or
 * realm, not like orphans.
 */
@Component
public class KeycloakOrphanCleanup {

    private static final Logger log = LoggerFactory.getLogger(KeycloakOrphanCleanup.class);
    private static final int PAGE = 100;

    private final KeycloakAdminClient admin;
    private final AppUserRepository users;
    private final Clock clock;
    private final boolean enabled;
    private final Duration grace;
    private final int maxDeletions;

    public KeycloakOrphanCleanup(KeycloakAdminClient admin, AppUserRepository users, Clock clock,
                                 @Value("${nexlify.users.keycloak.orphan-cleanup.enabled:true}") boolean enabled,
                                 @Value("${nexlify.users.keycloak.orphan-cleanup.grace:10m}") Duration grace,
                                 @Value("${nexlify.users.keycloak.orphan-cleanup.max-deletions:20}") int maxDeletions) {
        this.admin = admin;
        this.users = users;
        this.clock = clock;
        this.enabled = enabled;
        this.grace = grace;
        this.maxDeletions = maxDeletions;
    }

    public record Result(int scanned, List<String> orphans, boolean deleted) {
    }

    @Scheduled(fixedDelayString = "${nexlify.users.keycloak.orphan-cleanup.interval-ms:600000}",
            initialDelayString = "${nexlify.users.keycloak.orphan-cleanup.initial-delay-ms:120000}")
    @SchedulerLock(name = "users-keycloak-orphan-cleanup", lockAtMostFor = "PT9M", lockAtLeastFor = "PT30S")
    public void scheduled() {
        if (!enabled || !admin.configured()) {
            return;
        }
        MDC.put(CorrelationId.MDC_KEY, UUID.randomUUID().toString());
        try {
            cleanup();
        } catch (RuntimeException e) {
            log.warn("Keycloak orphan cleanup failed (next run in 10 min): {}", e.toString());
        } finally {
            MDC.remove(CorrelationId.MDC_KEY);
        }
    }

    public Result cleanup() {
        Instant youngerThan = clock.instant().minus(grace);
        List<Map<String, Object>> orphans = new ArrayList<>();
        int scanned = 0;
        for (int first = 0; ; first += PAGE) {
            List<Map<String, Object>> page = admin.listUsers(first, PAGE);
            scanned += page.size();
            page.stream().filter(u -> isOrphan(u, youngerThan)).forEach(orphans::add);
            if (page.size() < PAGE) {
                break;
            }
        }
        List<String> names = orphans.stream().map(u -> String.valueOf(u.get("username"))).toList();
        if (orphans.isEmpty()) {
            log.info("Keycloak orphan cleanup: {} Keycloak users, no orphans", scanned);
            return new Result(scanned, names, false);
        }
        if (orphans.size() > maxDeletions) {
            log.error("Keycloak orphan cleanup ABORTED: {} of {} Keycloak users have no Nexlify account (limit {}): {}"
                    + " - check the users database / realm before deleting anything", orphans.size(), scanned,
                    maxDeletions, names);
            return new Result(scanned, names, false);
        }
        for (Map<String, Object> u : orphans) {
            admin.deleteUser(String.valueOf(u.get("id")));
            log.warn("Keycloak orphan cleanup: deleted Keycloak user {} ({}) - no Nexlify account", u.get("username"),
                    u.get("id"));
        }
        return new Result(scanned, names, true);
    }

    boolean isOrphan(Map<String, Object> u, Instant youngerThan) {
        String username = string(u.get("username"));
        if (username == null || username.startsWith("service-account-") || u.get("serviceAccountClientLink") != null) {
            return false;
        }
        if (u.get("createdTimestamp") instanceof Number created
                && Instant.ofEpochMilli(created.longValue()).isAfter(youngerThan)) {
            return false;
        }
        String email = string(u.get("email"));
        if ((email != null && users.findByEmailIgnoreCase(email).isPresent())
                || users.findByEmailIgnoreCase(username).isPresent()) {
            return false;
        }
        return nexlifyUserId(u).map(id -> !users.existsById(id)).orElse(true);
    }

    @SuppressWarnings("unchecked")
    private static java.util.Optional<UUID> nexlifyUserId(Map<String, Object> u) {
        if (!(u.get("attributes") instanceof Map<?, ?> attrs) || !(attrs.get("nexlify_user_id") instanceof List<?> ids)
                || ids.isEmpty()) {
            return java.util.Optional.empty();
        }
        try {
            return java.util.Optional.of(UUID.fromString(String.valueOf(ids.getFirst())));
        } catch (IllegalArgumentException e) {
            return java.util.Optional.empty();
        }
    }

    private static String string(Object o) {
        return o == null || String.valueOf(o).isBlank() ? null : String.valueOf(o);
    }
}
