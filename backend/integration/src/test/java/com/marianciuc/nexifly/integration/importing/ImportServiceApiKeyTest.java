package com.marianciuc.nexifly.integration.importing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantGuard;
import com.marianciuc.nexifly.commons.error.ForbiddenException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import com.marianciuc.nexifly.integration.connection.ConnectionRepository;
import com.marianciuc.nexifly.integration.events.IntegrationEvents;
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

/** WS-0b: an API key acts on its own connection only. */
class ImportServiceApiKeyTest {

    static final UUID COMPANY = UUID.randomUUID();
    final UUID own = UUID.randomUUID();
    final UUID foreign = UUID.randomUUID();
    ImportJobRepository jobs = mock(ImportJobRepository.class);
    ConnectionRepository connections = mock(ConnectionRepository.class);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    ImportService service() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new CurrentUser(own, COMPANY, Set.of("INTEGRATION_CLIENT"), Set.of("SELL")), null, List.of()));
        return new ImportService(jobs, mock(ImportRowRepository.class), connections, new TenantGuard(),
                mock(IntegrationEvents.class), Clock.systemUTC(), JsonMapper.builder().build(),
                new IntegrationProperties(null, null, null, null, null, null, null, null, null));
    }

    @Test
    void startOnAnotherConnectionIs403() {
        ImportService service = service();
        var in = new ImportDtos.StartImportInput(foreign.toString(), "OFFERS", "f.csv", 0, null, "k-1", false, null, null,
                null);
        assertThatThrownBy(() -> service.start(in)).isInstanceOf(ForbiddenException.class)
                .extracting("code").isEqualTo("API_KEY_CONNECTION_MISMATCH");
    }

    @Test
    void listIsPinnedToTheOwnConnectionEvenWhenAnotherIsAsked() {
        ImportService service = service();
        when(jobs.findByCompanyIdAndConnectionIdOrderByCreatedAtDesc(eq(COMPANY), eq(own), any(Pageable.class)))
                .thenReturn(List.of());
        service.list(foreign.toString(), null);
        verify(jobs).findByCompanyIdAndConnectionIdOrderByCreatedAtDesc(eq(COMPANY), eq(own), any(Pageable.class));
    }

    @Test
    void jobOfAnotherConnectionIs404() {
        ImportService service = service();
        ImportJobEn job = new ImportJobEn();
        job.setId(7L);
        job.setCompanyId(COMPANY);
        job.setKind("OFFERS");
        job.setConnectionId(foreign);
        when(jobs.findById(7L)).thenReturn(Optional.of(job));
        assertThatThrownBy(() -> service.get("7")).isInstanceOf(NotFoundException.class);

        job.setConnectionId(own);
        when(connections.findById(own)).thenReturn(Optional.empty());
        assertThat(service.get("7").id()).isEqualTo("7");
    }
}
