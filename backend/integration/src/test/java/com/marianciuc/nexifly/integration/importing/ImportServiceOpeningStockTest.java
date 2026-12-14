package com.marianciuc.nexifly.integration.importing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantGuard;
import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import com.marianciuc.nexifly.integration.connection.ConnectionRepository;
import com.marianciuc.nexifly.integration.events.IntegrationEvents;
import com.marianciuc.nexifly.integration.importing.ImportDtos.ImportJob;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.json.JsonMapper;

/** Jobs without a connection (OPENING_STOCK) are listed and read with their stored report. */
class ImportServiceOpeningStockTest {

    static final UUID COMPANY = UUID.randomUUID();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void jobWithoutConnectionIsListedAndCarriesItsReport() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new CurrentUser(UUID.randomUUID(), COMPANY, Set.of("COMPANY_ADMIN"), Set.of()), null, List.of()));
        ImportJobRepository jobs = mock(ImportJobRepository.class);
        ConnectionRepository connections = mock(ConnectionRepository.class);
        ImportJobEn job = new ImportJobEn();
        job.setId(3100L);
        job.setCompanyId(COMPANY);
        job.setKind("OPENING_STOCK");
        job.setResultJson("{\"valid\":true,\"documentNumbers\":[\"PW/MAG-1/2026/12/1\"]}");
        when(jobs.findByCompanyIdOrderByCreatedAtDesc(eq(COMPANY), any(Pageable.class))).thenReturn(List.of(job));
        when(jobs.findById(3100L)).thenReturn(Optional.of(job));
        when(connections.findByCompanyIdOrderByCreatedAtDesc(COMPANY)).thenReturn(List.of());
        ImportService service = new ImportService(jobs, mock(ImportRowRepository.class), connections,
                new TenantGuard(), mock(IntegrationEvents.class), Clock.systemUTC(), JsonMapper.builder().build(),
                new IntegrationProperties(null, null, null, null, null, null, null, null, null));

        ImportJob listed = service.list(null, null).getFirst();
        ImportJob read = service.get("3100");

        assertThat(listed.connectionId()).isNull();
        assertThat(listed.kind()).isEqualTo("OPENING_STOCK");
        assertThat(listed.result().toString()).contains("PW/MAG-1/2026/12/1");
        assertThat(read.connectionId()).isNull();
        assertThat(read.result().toString()).contains("\"valid\"");
    }

    @Test
    void connectionImportCannotReuseAnOpeningStockKey() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new CurrentUser(UUID.randomUUID(), COMPANY, Set.of("COMPANY_ADMIN"), Set.of()), null, List.of()));
        ImportJobRepository jobs = mock(ImportJobRepository.class);
        ImportJobEn job = new ImportJobEn();
        job.setKind("OPENING_STOCK");
        when(jobs.findByCompanyIdAndIdempotencyKey(COMPANY, "k1")).thenReturn(Optional.of(job));
        ImportService service = new ImportService(jobs, mock(ImportRowRepository.class),
                mock(ConnectionRepository.class), new TenantGuard(), mock(IntegrationEvents.class), Clock.systemUTC(),
                JsonMapper.builder().build(),
                new IntegrationProperties(null, null, null, null, null, null, null, null, null));
        ImportDtos.StartImportInput in = new ImportDtos.StartImportInput("c", "OFFERS", "f", 0, null, "k1", false, null,
                null, null);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.start(in))
                .isInstanceOf(com.marianciuc.nexifly.commons.error.ConflictException.class)
                .extracting("code").isEqualTo("IDEMPOTENCY_CONFLICT");
    }

    private ImportService serviceWith(ImportJobRepository jobs, ConnectionRepository connections, String... roles) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new CurrentUser(UUID.randomUUID(), COMPANY, Set.of(roles), Set.of()), null, List.of()));
        return new ImportService(jobs, mock(ImportRowRepository.class), connections, new TenantGuard(),
                mock(IntegrationEvents.class), Clock.systemUTC(), JsonMapper.builder().build(),
                new IntegrationProperties(null, null, null, null, null, null, null, null, null));
    }

    private ImportJobEn job(long id, String kind, String createdBy) {
        ImportJobEn job = new ImportJobEn();
        job.setId(id);
        job.setCompanyId(COMPANY);
        job.setKind(kind);
        job.setCreatedBy(createdBy);
        return job;
    }

    @Test
    void jobViewCarriesWhoStartedIt() {
        ImportJobRepository jobs = mock(ImportJobRepository.class);
        ConnectionRepository connections = mock(ConnectionRepository.class);
        when(jobs.findById(1L)).thenReturn(Optional.of(job(1L, "OPENING_STOCK", "anna@firma.pl")));
        when(jobs.findById(2L)).thenReturn(Optional.of(job(2L, "OFFERS", "piotr@firma.pl")));
        ImportService service = serviceWith(jobs, connections, "COMPANY_ADMIN");

        assertThat(service.get("1").createdBy()).isEqualTo("anna@firma.pl");
        assertThat(service.get("2").createdBy()).isEqualTo("piotr@firma.pl");
    }

    @Test
    void supervisorReadsOnlyOpeningStockJobs() {
        ImportJobRepository jobs = mock(ImportJobRepository.class);
        when(jobs.findById(1L)).thenReturn(Optional.of(job(1L, "OPENING_STOCK", "anna@firma.pl")));
        when(jobs.findById(2L)).thenReturn(Optional.of(job(2L, "OFFERS", "piotr@firma.pl")));
        ImportService service = serviceWith(jobs, mock(ConnectionRepository.class), "WAREHOUSE_SUPERVISOR");

        assertThat(service.get("1").kind()).isEqualTo("OPENING_STOCK");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.get("2"))
                .isInstanceOf(com.marianciuc.nexifly.commons.error.ForbiddenException.class);
    }

    @Test
    void supervisorListsOnlyOpeningStockJobsNewestFirstWithCreator() {
        ImportJobRepository jobs = mock(ImportJobRepository.class);
        ImportJobEn mine = job(5L, "OPENING_STOCK", "anna@firma.pl");
        mine.setResultJson("{\"valid\":true}");
        org.mockito.ArgumentCaptor<Pageable> page = org.mockito.ArgumentCaptor.forClass(Pageable.class);
        when(jobs.findByCompanyIdAndKindOrderByCreatedAtDesc(eq(COMPANY), eq("OPENING_STOCK"), page.capture()))
                .thenReturn(List.of(mine));
        ConnectionRepository connections = mock(ConnectionRepository.class);
        ImportService service = serviceWith(jobs, connections, "WAREHOUSE_SUPERVISOR");

        List<ImportJob> listed = service.list("00000000-0000-0000-0000-000000000001", null);

        assertThat(listed).hasSize(1);
        assertThat(listed.getFirst().kind()).isEqualTo("OPENING_STOCK");
        assertThat(listed.getFirst().createdBy()).isEqualTo("anna@firma.pl");
        assertThat(listed.getFirst().result().toString()).contains("valid");
        assertThat(page.getValue().getPageSize()).isEqualTo(200);
        verify(jobs, never()).findByCompanyIdOrderByCreatedAtDesc(any(), any(Pageable.class));
        verify(jobs, never()).findByCompanyIdAndConnectionIdOrderByCreatedAtDesc(any(), any(), any(Pageable.class));
    }

    @Test
    void adminStillSeesEveryKindAndTheLimitIsClamped() {
        ImportJobRepository jobs = mock(ImportJobRepository.class);
        org.mockito.ArgumentCaptor<Pageable> page = org.mockito.ArgumentCaptor.forClass(Pageable.class);
        when(jobs.findByCompanyIdOrderByCreatedAtDesc(eq(COMPANY), page.capture()))
                .thenReturn(List.of(job(1L, "OFFERS", "a"), job(2L, "OPENING_STOCK", "b")));
        ConnectionRepository connections = mock(ConnectionRepository.class);
        ImportService service = serviceWith(jobs, connections, "COMPANY_ADMIN");

        assertThat(service.list(null, 5000)).extracting(ImportJob::kind).containsExactly("OFFERS", "OPENING_STOCK");
        assertThat(page.getValue().getPageSize()).isEqualTo(1000);
        service.list(null, 0);
        assertThat(page.getValue().getPageSize()).isEqualTo(1);
        verify(jobs, never()).findByCompanyIdAndKindOrderByCreatedAtDesc(any(), any(), any(Pageable.class));
    }
}
