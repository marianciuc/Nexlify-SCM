package com.marianciuc.nexifly.users.credit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

/** vault 32 §4 credit limit: own company or SYSTEM_INTERNAL, available = max(limit − used, 0), check ≤ available. */
class CreditLimitServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();

    private final CreditLimitRepository limits = mock(CreditLimitRepository.class);
    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final CreditLimitService service = new CreditLimitService(limits, companies);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void actAs(UUID company, String role) {
        SecurityContextHolder.getContext().setAuthentication(
                TestJwts.authentication(UUID.randomUUID(), company, List.of(role), List.of("BUY")));
    }

    private static CreditLimit limit(String value, String used) {
        CreditLimit l = new CreditLimit();
        l.setId(UUID.randomUUID());
        l.setCompanyId(COMPANY);
        l.setCreditLimit(new BigDecimal(value));
        l.setCreditUsed(new BigDecimal(used));
        l.setCurrency("PLN");
        l.setApprovedAt(Instant.parse("2026-11-01T10:00:00Z"));
        l.setCreatedAt(Instant.parse("2026-11-01T10:00:00Z"));
        return l;
    }

    @Test
    void ownCompanySeesItsLimitAndChecksAnAmount() {
        actAs(COMPANY, "PURCHASER");
        when(companies.existsById(COMPANY)).thenReturn(true);
        when(limits.findFirstByCompanyIdOrderByCreatedAtDesc(COMPANY)).thenReturn(Optional.of(limit("1000", "250.5")));

        CreditLimitService.CreditLimitView v = service.get(COMPANY);
        assertThat(v.creditLimit()).isEqualByComparingTo("1000.00");
        assertThat(v.available()).isEqualByComparingTo("749.50");
        assertThat(v.approvedAt()).isNotNull();
        assertThat(service.check(COMPANY, new BigDecimal("749.50")).allowed()).isTrue();
        assertThat(service.check(COMPANY, new BigDecimal("749.51")).allowed()).isFalse();
    }

    @Test
    void noGrantedLimitMeansZeroAndOverdrawnNeverGoesNegative() {
        actAs(TestJwts.SYSTEM_COMPANY_ID, "SYSTEM_INTERNAL");
        when(companies.existsById(COMPANY)).thenReturn(true);
        when(limits.findFirstByCompanyIdOrderByCreatedAtDesc(COMPANY)).thenReturn(Optional.empty());
        assertThat(service.get(COMPANY).available()).isEqualByComparingTo("0.00");
        assertThat(service.get(COMPANY).currency()).isEqualTo("PLN");

        CreditLimit over = limit("100", "150");
        over.setCurrency(null);
        when(limits.findFirstByCompanyIdOrderByCreatedAtDesc(COMPANY)).thenReturn(Optional.of(over));
        assertThat(service.get(COMPANY).available()).isEqualByComparingTo("0.00");
        assertThat(service.check(COMPANY, null).allowed()).isTrue();
    }

    @Test
    void foreignOrUnknownCompanyIs404() {
        actAs(UUID.randomUUID(), "COMPANY_ADMIN");
        when(companies.existsById(COMPANY)).thenReturn(true);
        assertThatThrownBy(() -> service.get(COMPANY)).isInstanceOf(NotFoundException.class);

        actAs(COMPANY, "PURCHASER");
        when(companies.existsById(COMPANY)).thenReturn(false);
        assertThatThrownBy(() -> service.get(COMPANY)).isInstanceOf(NotFoundException.class);
    }
}
