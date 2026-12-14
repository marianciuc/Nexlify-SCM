package com.marianciuc.nexifly.integration.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.marianciuc.nexifly.commons.plan.Entitlements;
import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.integration.apikey.ApiKeyEntry;
import com.marianciuc.nexifly.integration.apikey.ApiKeyRegistry;
import com.marianciuc.nexifly.integration.apikey.ApiKeysStale;
import com.marianciuc.nexifly.integration.plan.EntitlementsProjection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ApiKeySyncTest {

    static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    static final UUID PRO = UUID.fromString("00000000-0000-0000-0000-000000000020");
    static final UUID START = UUID.fromString("00000000-0000-0000-0000-000000000030");

    ConnectionRepository connections = mock(ConnectionRepository.class);
    ApiKeyRegistry registry = mock(ApiKeyRegistry.class);
    EntitlementsProjection projection = mock(EntitlementsProjection.class);
    ApiKeySync sync = new ApiKeySync(connections, registry, projection, Clock.fixed(NOW, ZoneOffset.UTC));

    ApiKeySyncTest() {
        when(projection.forCompany(PRO)).thenReturn(new EntitlementsPayload(PRO, 1, "MAGAZYN_PRO", List.of("MARKET"),
                List.of("API"), null, 10, null).toEntitlements());
        when(projection.forCompany(START)).thenReturn(Entitlements.startDefaults());
    }

    static ConnectionEn conn(UUID company, String hash, String status) {
        ConnectionEn c = new ConnectionEn();
        c.setId(UUID.randomUUID());
        c.setCompanyId(company);
        c.setName("ERP");
        c.setScopes("OFFERS,PRICE");
        c.setCapabilities("SELL");
        c.setKeyHash(hash);
        c.setStatus(status);
        c.setRateLimitPerMinute(600);
        return c;
    }

    @Test
    void activeKeyOfProCompanyIsPublishedWithItsScopesAndFeatureFlag() {
        ConnectionEn c = conn(PRO, "h-pro", ConnectionEn.ACTIVE);
        sync.publishAfterCommit(c);

        ArgumentCaptor<ApiKeyEntry> entry = ArgumentCaptor.forClass(ApiKeyEntry.class);
        verify(registry).put(eq("h-pro"), entry.capture(), eq(null));
        assertThat(entry.getValue().featureApi()).isTrue();
        assertThat(entry.getValue().scopes()).containsExactly("OFFERS", "PRICE");
        assertThat(entry.getValue().companyId()).isEqualTo(PRO.toString());
        assertThat(entry.getValue().connectionId()).isEqualTo(c.getId().toString());
    }

    @Test
    void companyWithoutTheApiFeatureStaysKnownButFlagged() {
        sync.publishAfterCommit(conn(START, "h-start", ConnectionEn.ACTIVE));
        ArgumentCaptor<ApiKeyEntry> entry = ArgumentCaptor.forClass(ApiKeyEntry.class);
        verify(registry).put(eq("h-start"), entry.capture(), eq(null));
        assertThat(entry.getValue().featureApi()).isFalse();
    }

    @Test
    void revokedKeyIsRemovedAtOnce() {
        ConnectionEn c = conn(PRO, "h-rev", ConnectionEn.REVOKED);
        c.setPreviousKeyHash("h-old");
        sync.publishAfterCommit(c);
        verify(registry).remove("h-rev");
        verify(registry).remove("h-old");
        verify(registry, never()).put(any(), any(), any());
    }

    @Test
    void rotationGraceKeepsThePreviousKeyUntilItExpires() {
        ConnectionEn c = conn(PRO, "h-new", ConnectionEn.ACTIVE);
        c.setPreviousKeyHash("h-prev");
        c.setPreviousKeyExpiresAt(NOW.plus(Duration.ofMinutes(30)));
        sync.publishAfterCommit(c);
        verify(registry).put(eq("h-new"), any(), eq(null));
        verify(registry).put(eq("h-prev"), any(), eq(Duration.ofMinutes(30)));
    }

    @Test
    void expiredGraceRemovesThePreviousKeyAndRetiredHashesGoImmediately() {
        ConnectionEn c = conn(PRO, "h-new", ConnectionEn.ACTIVE);
        c.setPreviousKeyHash("h-prev");
        c.setPreviousKeyExpiresAt(NOW.minusSeconds(1));
        sync.publishAfterCommit(c, "h-retired");
        verify(registry).remove("h-prev");
        verify(registry).remove("h-retired");
    }

    @Test
    void redisFailureDoesNotBreakTheBusinessTransaction() {
        org.mockito.Mockito.doThrow(new IllegalStateException("redis down")).when(registry).put(any(), any(), any());
        sync.publishAfterCommit(conn(PRO, "h", ConnectionEn.ACTIVE)); // does not throw; reconcile retries
    }

    @Test
    void planChangeResyncsTheCompany() {
        ConnectionEn c = conn(START, "h-start", ConnectionEn.ACTIVE);
        when(connections.findByCompanyIdOrderByCreatedAtDesc(START)).thenReturn(List.of(c));
        sync.onStale(new ApiKeysStale(START));
        verify(registry).put(eq("h-start"), any(), eq(null));
    }

    @Test
    void syncCompanySurvivesRedisErrors() {
        when(connections.findByCompanyIdOrderByCreatedAtDesc(PRO)).thenThrow(new IllegalStateException("db"));
        sync.syncCompany(PRO);
    }

    @Test
    void reconcileRepublishesActiveKeysAndDropsOrphans() {
        ConnectionEn a = conn(PRO, "h-a", ConnectionEn.ACTIVE);
        ConnectionEn b = conn(PRO, "h-b", ConnectionEn.ACTIVE);
        b.setPreviousKeyHash("h-b-prev");
        b.setPreviousKeyExpiresAt(NOW.plusSeconds(60));
        when(connections.findByStatus(ConnectionEn.ACTIVE)).thenReturn(List.of(a, b));
        when(registry.publishedHashes()).thenReturn(Set.of("h-a", "h-b", "h-b-prev", "h-ghost", "h-revoked"));

        assertThat(sync.reconcile()).isEqualTo(2);

        verify(registry).remove("h-ghost");
        verify(registry).remove("h-revoked");
        verify(registry, never()).remove("h-a");
        verify(registry, never()).remove("h-b-prev");
        verify(projection, org.mockito.Mockito.times(1)).forCompany(PRO); // plan looked up once per company
    }

    @Test
    void scheduledJobsNeverThrow() {
        when(connections.findByStatus(any())).thenThrow(new IllegalStateException("db"));
        sync.scheduledReconcile();
        when(registry.lastUsed()).thenThrow(new IllegalStateException("redis"));
        sync.scheduledFlush();
    }

    @Test
    void lastUsedMarkersAreFlushedForwardOnly() {
        UUID id = UUID.randomUUID();
        when(registry.lastUsed()).thenReturn(Map.of(id.toString(), 1_700_000_000_000L, "garbage", 5L));
        when(connections.touchLastUsed(id, Instant.ofEpochMilli(1_700_000_000_000L))).thenReturn(1);

        assertThat(sync.flushLastUsed()).isEqualTo(1);
        verify(registry).clearLastUsed(id.toString(), 1_700_000_000_000L);
    }
}
