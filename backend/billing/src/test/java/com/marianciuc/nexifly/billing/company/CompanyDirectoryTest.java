package com.marianciuc.nexifly.billing.company;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static com.marianciuc.nexifly.billing.BillingFixtures.CLOCK;
import static com.marianciuc.nexifly.billing.BillingFixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** F-19 source order: complete command payload → users billing-profile → local snapshot → transient failure. */
class CompanyDirectoryTest {

    private final CompanyProfileRepository repository = mock(CompanyProfileRepository.class);
    private final UsersClient usersClient = mock(UsersClient.class);
    private final CompanyDirectory directory = new CompanyDirectory(repository, usersClient, CLOCK);
    private final UUID id = UUID.randomUUID();

    {
        when(repository.save(any(CompanyProfile.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void completePayloadCreatesASnapshotWithoutCallingUsers() {
        when(repository.findById(id)).thenReturn(Optional.empty());

        CompanyProfile p = directory.resolve(new CompanyData(id, "Stalex Sp. z o.o.", "5840000001", "ul. Portowa 1, Gdańsk", null));

        assertThat(p.getCompanyId()).isEqualTo(id);
        assertThat(p.getName()).isEqualTo("Stalex Sp. z o.o.");
        assertThat(p.getNip()).isEqualTo("5840000001");
        assertThat(p.getAddress()).isEqualTo("ul. Portowa 1, Gdańsk");
        assertThat(p.getIban()).isEmpty();
        assertThat(p.getSyncedAt()).isEqualTo(NOW);
        verifyNoInteractions(usersClient);
    }

    @Test
    void completePayloadUpdatesTheSnapshotButKeepsKnownAddressAndIban() {
        CompanyProfile local = new CompanyProfile(id, "Old", "1", "ul. Stara 2", "PL00 1111");
        when(repository.findById(id)).thenReturn(Optional.of(local));

        CompanyProfile p = directory.resolve(new CompanyData(id, "New", "2", null, null));

        assertThat(p).isSameAs(local);
        assertThat(p.getName()).isEqualTo("New");
        assertThat(p.getNip()).isEqualTo("2");
        assertThat(p.getAddress()).isEqualTo("ul. Stara 2");
        assertThat(p.getIban()).isEqualTo("PL00 1111");

        directory.resolve(new CompanyData(id, "New", "2", "ul. Nowa 3", "PL99 2222"));
        assertThat(local.getAddress()).isEqualTo("ul. Nowa 3");
        assertThat(local.getIban()).isEqualTo("PL99 2222");
    }

    @Test
    void usersProfileRefreshesTheLocalSnapshot() {
        CompanyProfile local = new CompanyProfile(id, "Old", "1", "", "");
        local.setEmail("old@x.pl");
        when(repository.findById(id)).thenReturn(Optional.of(local));
        CompanyProfile fresh = new CompanyProfile(id, "Pomorze Bud", "5840000002", "Gdańsk", "PL11");
        fresh.setKybRisk("LOW");
        fresh.setKybVerified(true);
        fresh.setVerifiedAt(Instant.parse("2025-01-01T00:00:00Z"));
        fresh.setEmail("ksiegowosc@pomorze.pl");
        when(usersClient.fetchBillingProfile(id)).thenReturn(Optional.of(fresh));

        CompanyProfile p = directory.resolve(new CompanyData(id, null, null, null, null));

        assertThat(p).isSameAs(local);
        assertThat(p.getName()).isEqualTo("Pomorze Bud");
        assertThat(p.getNip()).isEqualTo("5840000002");
        assertThat(p.getAddress()).isEqualTo("Gdańsk");
        assertThat(p.getIban()).isEqualTo("PL11");
        assertThat(p.getKybRisk()).isEqualTo("LOW");
        assertThat(p.isKybVerified()).isTrue();
        assertThat(p.getVerifiedAt()).isEqualTo(Instant.parse("2025-01-01T00:00:00Z"));
        assertThat(p.getEmail()).isEqualTo("ksiegowosc@pomorze.pl");
        assertThat(p.getSyncedAt()).isEqualTo(NOW);
    }

    @Test
    void usersProfileWithoutOptionalFieldsKeepsTheLocalOnes() {
        CompanyProfile local = new CompanyProfile(id, "Old", "1", "", "");
        local.setEmail("old@x.pl");
        local.setVerifiedAt(Instant.parse("2024-01-01T00:00:00Z"));
        when(repository.findById(id)).thenReturn(Optional.of(local));
        when(usersClient.fetchBillingProfile(id)).thenReturn(Optional.of(new CompanyProfile(id, "N", "2", "", "")));

        CompanyProfile p = directory.resolve(new CompanyData(id, "only name", null, null, null));

        assertThat(p.getEmail()).isEqualTo("old@x.pl");
        assertThat(p.getVerifiedAt()).isEqualTo(Instant.parse("2024-01-01T00:00:00Z"));
        assertThat(p.getName()).isEqualTo("N");
    }

    @Test
    void firstUsersProfileIsStoredAsIs() {
        when(repository.findById(id)).thenReturn(Optional.empty());
        CompanyProfile fresh = new CompanyProfile(id, "Pomorze Bud", "5840000002", "", "");
        when(usersClient.fetchBillingProfile(id)).thenReturn(Optional.of(fresh));

        assertThat(directory.resolve(new CompanyData(id, null, null, null, null))).isSameAs(fresh);
        verify(repository).save(fresh);
    }

    @Test
    void usersDownFallsBackToACompleteSnapshotElseFailsTransiently() {
        when(usersClient.fetchBillingProfile(id)).thenReturn(Optional.empty());
        CompanyProfile local = new CompanyProfile(id, "Stalex", "5840000001", "", "");
        when(repository.findById(id)).thenReturn(Optional.of(local));
        assertThat(directory.resolve(new CompanyData(id, null, null, null, null))).isSameAs(local);
        verify(repository, never()).save(any());

        local.setNip(" ");
        assertThatThrownBy(() -> directory.resolve(new CompanyData(id, null, null, null, null)))
                .isInstanceOf(CompanyProfileUnavailableException.class)
                .hasMessageContaining(id.toString());

        when(repository.findById(id)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> directory.resolve(new CompanyData(id, "", "1", null, null)))
                .isInstanceOf(CompanyProfileUnavailableException.class);
    }

    @Test
    void findAndNameOfTolerateUnknownAndNullIds() {
        when(repository.findById(id)).thenReturn(Optional.of(new CompanyProfile(id, "Stalex", "1", null, null)));
        when(repository.findById(any(UUID.class))).thenAnswer(inv -> id.equals(inv.getArgument(0))
                ? Optional.of(new CompanyProfile(id, "Stalex", "1", null, null)) : Optional.empty());

        assertThat(directory.nameOf(id)).isEqualTo("Stalex");
        assertThat(directory.nameOf(UUID.randomUUID())).isEmpty();
        assertThat(directory.find(null)).isEmpty();
        assertThat(directory.nameOf(null)).isEmpty();
    }
}
