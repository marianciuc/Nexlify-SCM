package com.marianciuc.nexifly.users.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.users.domain.AppUser;
import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.domain.KybStatus;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import com.marianciuc.nexifly.users.subscription.SubscriptionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import tools.jackson.databind.json.JsonMapper;

/** users → Keycloak sync (ADR-005): attributes, roles, enabled flag, password on activation, event dispatch. */
class KeycloakSyncTest {

    private final KeycloakAdminClient admin = mock(KeycloakAdminClient.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final SubscriptionService subscriptions = mock(SubscriptionService.class);
    private final KeycloakSync sync = new KeycloakSync(admin, users, companies, subscriptions);

    private final UUID companyId = UUID.randomUUID();
    private final AppUser user = user("purchaser@acme.pl", AppUser.ACTIVE);

    @BeforeEach
    void marketEnabled() {
        when(subscriptions.marketEnabled(companyId)).thenReturn(true);
    }

    private AppUser user(String email, String status) {
        AppUser u = new AppUser();
        u.setId(UUID.randomUUID());
        u.setCompanyId(companyId);
        u.setEmail(email);
        u.setFullName("Jan Kowalski");
        u.setRoles(new LinkedHashSet<>(Set.of("PURCHASER")));
        u.setStatus(status);
        return u;
    }

    private Company company(KybStatus status, boolean blocked) {
        Company c = new Company();
        c.setId(companyId);
        c.setStatus(status);
        c.setBlocked(blocked);
        c.setCapabilities(new LinkedHashSet<>(Set.of("BUY")));
        return c;
    }

    @Test
    @SuppressWarnings("unchecked")
    void createsMissingUserWithClaimAttributesAndRoles() {
        when(companies.findById(companyId)).thenReturn(Optional.of(company(KybStatus.VERIFIED, false)));
        when(admin.findUserIdByEmail("purchaser@acme.pl")).thenReturn(Optional.empty());
        when(admin.createUser(any())).thenReturn("kc-1");

        assertThat(sync.syncUser(user)).isEqualTo("kc-1");

        ArgumentCaptor<Map<String, Object>> rep = ArgumentCaptor.forClass(Map.class);
        verify(admin).createUser(rep.capture());
        Map<String, Object> attributes = (Map<String, Object>) rep.getValue().get("attributes");
        assertThat(attributes).containsEntry("nexlify_user_id", List.of(user.getId().toString()))
                .containsEntry("company_id", List.of(companyId.toString()))
                .containsEntry("company_capabilities", List.of("BUY"));
        assertThat(rep.getValue()).containsEntry("username", "purchaser@acme.pl").containsEntry("enabled", true);
        verify(admin).setRealmRoles("kc-1", Set.of("PURCHASER"));
    }

    @Test
    void aUserCreatedConcurrentlyIsUpdatedInsteadOfFailingWith409() {
        // the invitation event and the activation both sync the same new user: the second create answers 409
        when(companies.findById(companyId)).thenReturn(Optional.of(company(KybStatus.VERIFIED, false)));
        when(admin.findUserIdByEmail("purchaser@acme.pl")).thenReturn(Optional.empty(), Optional.of("kc-7"));
        when(admin.createUser(any())).thenThrow(HttpClientErrorException.create(HttpStatus.CONFLICT, "Conflict",
                HttpHeaders.EMPTY, new byte[0], null));

        assertThat(sync.syncUser(user)).isEqualTo("kc-7");

        verify(admin).updateUser(eq("kc-7"), any());
        verify(admin).setRealmRoles("kc-7", Set.of("PURCHASER"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void blockedCompanyLosesCapabilitiesAndDeactivatedUserIsDisabled() {
        AppUser deactivated = user("x@acme.pl", AppUser.DEACTIVATED);
        when(companies.findById(companyId)).thenReturn(Optional.of(company(KybStatus.VERIFIED, true)));
        when(admin.findUserIdByEmail(anyString())).thenReturn(Optional.of("kc-2"));

        sync.syncUser(deactivated);

        ArgumentCaptor<Map<String, Object>> rep = ArgumentCaptor.forClass(Map.class);
        verify(admin).updateUser(eq("kc-2"), rep.capture());
        assertThat(((Map<String, Object>) rep.getValue().get("attributes")).get("company_capabilities"))
                .isEqualTo(List.of());
        assertThat(rep.getValue()).containsEntry("enabled", false);
        verify(admin, never()).createUser(any());
    }

    @Test
    void activationSetsThePasswordAndMapsOutagesTo503() {
        when(companies.findById(companyId)).thenReturn(Optional.of(company(KybStatus.VERIFIED, false)));
        when(admin.findUserIdByEmail(anyString())).thenReturn(Optional.of("kc-3"));

        sync.activate(user, "Haslo1234!");
        verify(admin).resetPassword("kc-3", "Haslo1234!");

        when(admin.findUserIdByEmail(anyString())).thenThrow(new ResourceAccessException("down"));
        assertThatThrownBy(() -> sync.activate(user, "Haslo1234!"))
                .isInstanceOf(DomainException.class)
                .hasFieldOrPropertyWithValue("code", "IDENTITY_PROVIDER_UNAVAILABLE");
    }

    @Test
    @SuppressWarnings("unchecked")
    void withoutMarketModuleTheClaimDropsBuyAndSell() {
        when(subscriptions.marketEnabled(companyId)).thenReturn(false);
        when(companies.findById(companyId)).thenReturn(Optional.of(company(KybStatus.VERIFIED, false)));
        when(admin.findUserIdByEmail("purchaser@acme.pl")).thenReturn(Optional.of("kc-1"));

        sync.syncUser(user);

        ArgumentCaptor<Map<String, Object>> rep = ArgumentCaptor.forClass(Map.class);
        verify(admin).updateUser(eq("kc-1"), rep.capture());
        assertThat(((Map<String, Object>) rep.getValue().get("attributes")).get("company_capabilities"))
                .isEqualTo(List.of());
    }

    @Test
    void listenerDispatchesUserAndCompanyEventsAndRethrowsFailures() {
        KeycloakSync mocked = mock(KeycloakSync.class);
        KeycloakSyncListener listener = new KeycloakSyncListener(mocked, JsonMapper.builder().build());
        UUID userId = UUID.randomUUID();

        assertThat(listener.handle("{\"eventType\":\"UserRolesChanged\",\"payload\":{\"userId\":\"" + userId + "\"}}"))
                .isTrue();
        assertThat(listener.handle("{\"eventType\":\"CompanyBlocked\",\"payload\":{\"companyId\":\"" + companyId + "\"}}"))
                .isTrue();
        assertThat(listener.handle("{\"eventType\":\"CompanyEntitlementsChanged\",\"payload\":{\"companyId\":\"" + companyId + "\"}}"))
                .isTrue();
        assertThat(listener.handle("{\"eventType\":\"CompanyRegistered\",\"payload\":{}}")).isFalse();
        verify(mocked).syncUser(userId);
        verify(mocked, org.mockito.Mockito.times(2)).syncCompany(companyId);

        org.mockito.Mockito.doThrow(new ResourceAccessException("down")).when(mocked).syncUser(userId);
        assertThatThrownBy(() -> listener.handle(
                "{\"eventType\":\"UserInvited\",\"payload\":{\"userId\":\"" + userId + "\"}}"))
                .isInstanceOf(ResourceAccessException.class);
    }
}
