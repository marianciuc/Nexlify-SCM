package com.marianciuc.nexifly.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.notification.domain.RecipientEn;
import com.marianciuc.nexifly.notification.domain.RecipientRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

/** Recipient projection (note 12 §2 "Определение получателей", T-NOT-01): upsert and role-based resolution. */
class RecipientServiceTest {

    static final Instant NOW = Instant.parse("2026-11-26T10:00:00Z");
    static final UUID COMPANY = UUID.randomUUID();
    final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    final RecipientRepository repository = mock(RecipientRepository.class);
    final RecipientService service = new RecipientService(jdbc, repository, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void touchWithoutUserIsIgnored() {
        service.touch(null, COMPANY, List.of("PURCHASER"), "a@b.pl");
        verifyNoInteractions(jdbc);
    }

    @Test
    void touchNormalisesRolesAndEmail() {
        UUID user = UUID.randomUUID();
        service.touch(user, COMPANY, List.of(" ROLE_PURCHASER ", "", "COMPANY_FINANCE", "ROLE_ADMIN"), "  Jan@Example.PL ");
        Object[] args = upsertArgs();
        assertThat(Arrays.asList(args)).containsExactly(user, COMPANY, "jan@example.pl",
                "ADMIN,COMPANY_FINANCE,PURCHASER", Timestamp.from(NOW));
    }

    @Test
    void blankEmailAndMissingRolesNeverOverwriteKnownValues() {
        UUID user = UUID.randomUUID();
        service.touch(user, null, null, "   ");
        Object[] args = upsertArgs();
        assertThat(args[2]).isNull();
        assertThat(args[3]).isEqualTo("");
    }

    @Test
    void emptyRoleListIsStoredAsEmptyCsv() {
        service.touch(UUID.randomUUID(), COMPANY, List.of("  "), null);
        Object[] args = upsertArgs();
        assertThat(args[2]).isNull();
        assertThat(args[3]).isEqualTo("");
    }

    @Test
    void eventProjectionAlsoSetsActiveFlag() {
        UUID user = UUID.randomUUID();
        service.upsertFromEvent(user, COMPANY, Set.of("PURCHASER"), "x@y.pl", false);
        verify(jdbc).update(contains("INSERT INTO recipients"), any(Object[].class));
        verify(jdbc).update("UPDATE recipients SET active = ? WHERE user_id = ?", false, user);
    }

    @Test
    void resolveWithoutCompanyIsEmpty() {
        assertThat(service.resolve(null, Set.of("PURCHASER"))).isEmpty();
        verifyNoInteractions(repository);
    }

    @Test
    void T_NOT_01_resolveReturnsRoleHoldersOrWholeCompany() {
        RecipientEn buyer = recipient("PURCHASER,COMPANY_ADMIN");
        RecipientEn finance = recipient("COMPANY_FINANCE");
        when(repository.findByCompanyIdAndActiveTrue(COMPANY)).thenReturn(List.of(buyer, finance));

        assertThat(service.resolve(COMPANY, Set.of("COMPANY_FINANCE", "LOGISTICS_OPERATOR"))).containsExactly(finance);
        assertThat(service.resolve(COMPANY, Set.of())).containsExactly(buyer, finance);
        assertThat(service.resolve(COMPANY, null)).containsExactly(buyer, finance);
        // projection incomplete: nobody has the role → every active user of the company
        assertThat(service.resolve(COMPANY, Set.of("SALES_MANAGER"))).containsExactly(buyer, finance);
    }

    @Test
    void localeFromTheStompConnectHeaderIsStoredWhenSupported() {
        UUID user = UUID.randomUUID();
        service.updateLocale(user, "en-GB,en;q=0.9,pl;q=0.8");
        verify(jdbc).update("UPDATE recipients SET locale = ? WHERE user_id = ? AND locale <> ?", "en", user, "en");
    }

    @Test
    void unsupportedOrMissingLocaleIsIgnored() {
        service.updateLocale(UUID.randomUUID(), "de-DE");
        service.updateLocale(UUID.randomUUID(), " ");
        service.updateLocale(UUID.randomUUID(), null);
        service.updateLocale(null, "ru");
        verifyNoInteractions(jdbc);
    }

    @Test
    void anyCompanyCollectsExactRoleHoldersOnceWithoutFallback() {
        RecipientEn seller = recipient("SALES_MANAGER,COMPANY_ADMIN");
        RecipientEn other = recipient("SALES_MANAGER");
        RecipientEn lookalike = recipient("SALES_MANAGER_X");
        when(repository.findByActiveTrueAndRolesContaining("SALES_MANAGER")).thenReturn(List.of(seller, other, lookalike));
        when(repository.findByActiveTrueAndRolesContaining("COMPANY_ADMIN")).thenReturn(List.of(seller));

        assertThat(service.resolve(com.marianciuc.nexifly.notification.routing.NotificationIntent.ANY_COMPANY,
                Set.of("SALES_MANAGER", "COMPANY_ADMIN"))).containsExactlyInAnyOrder(seller, other);
        assertThat(service.resolve(com.marianciuc.nexifly.notification.routing.NotificationIntent.ANY_COMPANY,
                Set.of())).isEmpty();
    }

    private Object[] upsertArgs() {
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(anyString(), args.capture());
        return args.getValue();
    }

    private static RecipientEn recipient(String roles) {
        RecipientEn r = new RecipientEn();
        r.setUserId(UUID.randomUUID());
        r.setCompanyId(COMPANY);
        r.setRoles(roles);
        return r;
    }
}
