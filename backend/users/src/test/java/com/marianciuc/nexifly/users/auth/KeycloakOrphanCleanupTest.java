package com.marianciuc.nexifly.users.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.users.domain.AppUser;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** BL-04 orphan cleanup (note 32 §3.1): only Keycloak users without any Nexlify account are deleted. */
class KeycloakOrphanCleanupTest {

    static final Instant NOW = Instant.parse("2026-11-26T12:00:00Z");
    static final UUID KNOWN_ID = UUID.fromString("10000000-0000-0000-0000-000000000012");

    private final KeycloakAdminClient admin = mock(KeycloakAdminClient.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final List<Map<String, Object>> realm = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(users.findByEmailIgnoreCase(anyString())).thenReturn(Optional.empty());
        when(users.findByEmailIgnoreCase("purchaser@baltyk.pl")).thenReturn(Optional.of(new AppUser()));
        when(users.existsById(KNOWN_ID)).thenReturn(true);
        when(admin.listUsers(anyInt(), anyInt())).thenAnswer(i -> {
            int first = i.getArgument(0);
            int max = i.getArgument(1);
            return realm.subList(Math.min(first, realm.size()), Math.min(first + max, realm.size()));
        });
    }

    private KeycloakOrphanCleanup cleanup(int maxDeletions) {
        return new KeycloakOrphanCleanup(admin, users, Clock.fixed(NOW, ZoneOffset.UTC), true, Duration.ofMinutes(10),
                maxDeletions);
    }

    private static Map<String, Object> kc(String id, String username, Duration age, String nexlifyUserId) {
        Map<String, Object> u = new HashMap<>();
        u.put("id", id);
        u.put("username", username);
        u.put("email", username.contains("@") ? username : null);
        u.put("createdTimestamp", NOW.minus(age).toEpochMilli());
        if (nexlifyUserId != null) {
            u.put("attributes", Map.of("nexlify_user_id", List.of(nexlifyUserId)));
        }
        return u;
    }

    @Test
    void deletesOnlyOldUsersWithoutANexlifyAccount() {
        realm.add(kc("kc-1", "purchaser@baltyk.pl", Duration.ofDays(30), null));          // matched by e-mail
        realm.add(kc("kc-2", "renamed@baltyk.pl", Duration.ofDays(30), KNOWN_ID.toString())); // matched by attribute
        realm.add(kc("kc-3", "service-account-application-client", Duration.ofDays(30), null));
        realm.add(kc("kc-4", "fresh@new.pl", Duration.ofMinutes(2), null));               // in-flight registration
        realm.add(kc("kc-5", "ghost@nowhere.pl", Duration.ofHours(2), null));             // orphan
        realm.add(kc("kc-6", "stale@nowhere.pl", Duration.ofHours(2), UUID.randomUUID().toString())); // orphan

        KeycloakOrphanCleanup.Result r = cleanup(20).cleanup();

        assertThat(r.scanned()).isEqualTo(6);
        assertThat(r.orphans()).containsExactly("ghost@nowhere.pl", "stale@nowhere.pl");
        verify(admin).deleteUser("kc-5");
        verify(admin).deleteUser("kc-6");
        verify(admin, never()).deleteUser("kc-1");
        verify(admin, never()).deleteUser("kc-2");
        verify(admin, never()).deleteUser("kc-3");
        verify(admin, never()).deleteUser("kc-4");
    }

    @Test
    void pagesThroughLargeRealmsAndAbortsAboveTheSafetyLimit() {
        for (int i = 0; i < 150; i++) {
            realm.add(kc("kc-" + i, "user" + i + "@gone.pl", Duration.ofDays(1), null));
        }

        KeycloakOrphanCleanup.Result r = cleanup(20).cleanup();

        assertThat(r.scanned()).isEqualTo(150);
        assertThat(r.orphans()).hasSize(150);
        assertThat(r.deleted()).isFalse();
        verify(admin, never()).deleteUser(anyString());
    }
}
