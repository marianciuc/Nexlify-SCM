package com.marianciuc.nexifly.users.company;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import org.junit.jupiter.api.Test;

/** {@code GET /api/v1/companies/by-nip/{nip}} (integration PRICE agreements, note 24 §5.3). */
class CompanyByNipTest {

    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final CompanyService service = new CompanyService(companies, null, null, null, null, null,
            Clock.systemUTC());
    private final InternalCompanyLookupController controller = new InternalCompanyLookupController(service);

    @Test
    void findsTheCompanyByNormalizedNip() {
        Company c = new Company();
        UUID id = UUID.randomUUID();
        c.setId(id);
        c.setName("Hurtownia Alfa");
        c.setNip("5260250995");
        when(companies.findByNip("5260250995")).thenReturn(Optional.of(c));

        CompanyService.CompanyByNip found = controller.byNip("PL 526-025-09-95");

        assertThat(found.companyId()).isEqualTo(id);
        assertThat(found.name()).isEqualTo("Hurtownia Alfa");
        assertThat(found.nip()).isEqualTo("5260250995");
        assertThat(found.blocked()).isFalse();
    }

    @Test
    void unknownNipIs404AndBadChecksum422() {
        when(companies.findByNip("5260250995")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> controller.byNip("5260250995")).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> controller.byNip("5260250994")).isInstanceOf(ValidationException.class);
    }
}
