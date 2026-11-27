package com.marianciuc.nexifly.integration.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.marianciuc.nexifly.integration.events.IntegrationEvents;
import com.marianciuc.nexifly.integration.registry.RegistryCheckDtos.CheckRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/** Idempotency per caseId, rerun, stale-run guard and the outbox event (T-INT-10, note 37 §4). */
class RegistryCheckServiceTest {

    private final Map<UUID, RegistryCheckEn> rows = new ConcurrentHashMap<>();
    private final RegistryCheckRepository repo = mock(RegistryCheckRepository.class);
    private final RegistryCheckRunner runner = mock(RegistryCheckRunner.class);
    private final IntegrationEvents events = mock(IntegrationEvents.class);
    private RegistryCheckService service;
    private final List<RegistryResult> ok = List.of(
            RegistryResult.found(RegistryName.VAT_WHITELIST, "MOCK", RegistryFixtures.CLOCK.instant(),
                    RegistryRecord.builder().statusVat("Czynny").build()),
            RegistryResult.unavailable(RegistryName.REGON, "MOCK", RegistryFixtures.CLOCK.instant(), "TIMEOUT"));

    @BeforeEach
    void setUp() {
        when(repo.save(any())).thenAnswer(i -> {
            RegistryCheckEn e = i.getArgument(0);
            rows.put(e.getId(), e);
            return e;
        });
        when(repo.findById(any())).thenAnswer(i -> Optional.ofNullable(rows.get(i.<UUID>getArgument(0))));
        when(repo.findByCaseId(any())).thenAnswer(i -> rows.values().stream()
                .filter(r -> r.getCaseId().equals(i.getArgument(0))).findFirst());
        when(runner.check(anyString(), any(), anyBoolean())).thenReturn(ok);
        PlatformTransactionManager ptm = mock(PlatformTransactionManager.class);
        when(ptm.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new RegistryCheckService(repo, runner, events, new TransactionTemplate(ptm), RegistryFixtures.JSON,
                RegistryFixtures.CLOCK, Runnable::run);
    }

    private static CheckRequest req(UUID caseId, boolean rerun) {
        return new CheckRequest(caseId, UUID.fromString("00000000-0000-0000-0000-000000000020"), "7122903451",
                "PL84101010230000261395123456", false, rerun ? "RECHECK" : null, rerun, false);
    }

    @Test
    void sameCaseGivesTheSameCheckAndRunsOnce() {
        UUID caseId = UUID.randomUUID();
        RegistryCheckEn first = service.request(req(caseId, false));
        RegistryCheckEn again = service.request(req(caseId, false));

        assertThat(again.getId()).isEqualTo(first.getId());
        verify(runner, times(1)).check("7122903451", "PL84101010230000261395123456", false);
        RegistryCheckEn row = rows.get(first.getId());
        assertThat(row.getStatus()).isEqualTo("PARTIAL");
        assertThat(row.getMode()).isEqualTo("MOCK");
        assertThat(row.getResults()).contains("\"registry\":\"REGON\"", "\"status\":\"UNAVAILABLE\"");
        ArgumentCaptor<List<RegistryResult>> published = ArgumentCaptor.captor();
        verify(events, times(1)).registryCheckCompleted(eq(row), published.capture());
        assertThat(published.getValue()).isEqualTo(ok);
    }

    @Test
    void rerunExecutesAgainUnderTheSameCheckId() {
        UUID caseId = UUID.randomUUID();
        RegistryCheckEn first = service.request(req(caseId, false));
        RegistryCheckEn rerun = service.request(req(caseId, true));

        assertThat(rerun.getId()).isEqualTo(first.getId());
        assertThat(rows.get(first.getId()).getRuns()).isEqualTo(2);
        assertThat(rows.get(first.getId()).getPurpose()).isEqualTo("RECHECK");
        verify(runner, times(2)).check(anyString(), any(), anyBoolean());
        verify(events, times(2)).registryCheckCompleted(any(), any());
    }

    @Test
    void supersededRunDoesNotComplete() {
        RegistryCheckEn c = new RegistryCheckEn();
        c.setId(UUID.randomUUID());
        c.setCaseId(UUID.randomUUID());
        c.setNip("7122903451");
        c.setStatus("RUNNING");
        c.setRunToken(UUID.randomUUID());
        rows.put(c.getId(), c);

        service.execute(c.getId(), UUID.randomUUID());

        verify(runner, never()).check(anyString(), any(), anyBoolean());
        assertThat(c.getStatus()).isEqualTo("RUNNING");
    }

    @Test
    void staleRunningChecksAreResumed() {
        RegistryCheckEn c = new RegistryCheckEn();
        c.setId(UUID.randomUUID());
        c.setCaseId(UUID.randomUUID());
        c.setCompanyId(UUID.randomUUID());
        c.setNip("7122903451");
        c.setStatus("RUNNING");
        c.setRunToken(UUID.randomUUID());
        c.setStartedAt(RegistryFixtures.CLOCK.instant().minus(Duration.ofMinutes(10)));
        rows.put(c.getId(), c);
        when(repo.findTop20ByStatusAndStartedAtBeforeOrderByStartedAtAsc(eq("RUNNING"), any())).thenReturn(List.of(c));

        service.resumeStale(Duration.ofMinutes(2));

        assertThat(c.getStatus()).isEqualTo("PARTIAL");
        assertThat(c.getRuns()).isEqualTo(1);
        verify(events).registryCheckCompleted(eq(c), any());
    }
}
