package com.marianciuc.nexifly.billing.connect;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.payment.gateway.PaymentGateway;
import com.marianciuc.nexifly.commons.error.DomainException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static com.marianciuc.nexifly.billing.BillingFixtures.CLOCK;
import static com.marianciuc.nexifly.billing.BillingFixtures.login;
import static com.marianciuc.nexifly.billing.BillingFixtures.logout;
import static com.marianciuc.nexifly.billing.BillingFixtures.money;
import static com.marianciuc.nexifly.billing.BillingFixtures.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConnectServiceTest {

    private final SellerAccountRepository accounts = mock(SellerAccountRepository.class);
    private final SellerTransferRepository transfers = mock(SellerTransferRepository.class);
    private final PaymentGateway gateway = mock(PaymentGateway.class);
    private final TransferService transferService = mock(TransferService.class);
    private final ConnectService service = new ConnectService(accounts, transfers, gateway, transferService,
            new ConnectProperties("http://r", "http://f", 5), CLOCK);
    private final UUID company = UUID.randomUUID();

    ConnectServiceTest() {
        login(user(company, "COMPANY_ADMIN"));
        when(gateway.name()).thenReturn("stripe");
        when(accounts.save(any(SellerAccount.class))).thenAnswer(i -> i.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        logout();
    }

    private static PaymentGateway.ConnectedAccount remote(boolean submitted, boolean ready) {
        return new PaymentGateway.ConnectedAccount("acct_1", submitted, ready, ready, ready,
                ready ? List.of() : List.of("external_account", "tos"), ready ? null : "requirements.past_due");
    }

    private SellerAccount stored(boolean ready, String gw) {
        SellerAccount a = new SellerAccount();
        a.setCompanyId(company);
        a.setGateway(gw);
        a.setAccountId("acct_1");
        a.setDetailsSubmitted(ready);
        a.setTransfersEnabled(ready);
        a.setPayoutsEnabled(ready);
        a.setRequirementsDue(ready ? "" : "a,b");
        when(accounts.findById(company)).thenReturn(Optional.of(a));
        return a;
    }

    @Test
    void statusWithoutAnAccountIsNotCreated() {
        when(accounts.findById(company)).thenReturn(Optional.empty());
        when(gateway.supportsSimulation()).thenReturn(true);
        ConnectViews.AccountStatus s = service.status();
        assertThat(s.status()).isEqualTo("NOT_CREATED");
        assertThat(s.simulation()).isTrue();
    }

    @Test
    void statusMapsPendingRestrictedActiveAndCountsWaitingTransfers() {
        SellerAccount a = stored(false, "stripe");
        SellerTransfer waiting = new SellerTransfer();
        waiting.setKind(SellerTransfer.TRANSFER);
        waiting.setStatus(SellerTransfer.PENDING);
        waiting.setAmount(money("50"));
        SellerTransfer done = new SellerTransfer();
        done.setKind(SellerTransfer.TRANSFER);
        done.setStatus(SellerTransfer.PAID);
        done.setAmount(money("10"));
        when(transfers.findBySellerCompanyIdOrderByCreatedAtDesc(company)).thenReturn(List.of(waiting, done));

        ConnectViews.AccountStatus pending = service.status();
        assertThat(pending.status()).isEqualTo("PENDING");
        assertThat(pending.pendingTransfers()).isEqualTo(1);
        assertThat(pending.pendingAmount()).isEqualTo("50.00");
        assertThat(pending.requirementsDue()).containsExactly("a", "b");

        a.setDetailsSubmitted(true);
        assertThat(service.status().status()).isEqualTo("RESTRICTED");
        a.setTransfersEnabled(true);
        a.setPayoutsEnabled(true);
        a.setRequirementsDue(null);
        assertThat(service.status().status()).isEqualTo("ACTIVE");
    }

    @Test
    void onboardingCreatesTheAccountOnceAndReturnsALink() {
        when(accounts.findById(company)).thenReturn(Optional.empty());
        when(gateway.createConnectedAccount(any(), any(), anyString())).thenReturn(remote(false, false));
        when(gateway.createAccountLink("acct_1", "http://f", "http://r")).thenReturn("https://connect.stripe.com/x");

        assertThat(service.onboarding().url()).isEqualTo("https://connect.stripe.com/x");
        verify(gateway).createConnectedAccount(any(), any(), anyString());

        stored(false, "stripe");
        service.onboarding();
        verify(gateway).createConnectedAccount(any(), any(), anyString()); // not again
    }

    @Test
    void anAccountOfAnotherProviderIsRefused() {
        stored(false, "fake");
        assertThatThrownBy(service::onboarding).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.getCode()).isEqualTo("CONNECT_ACCOUNT_GATEWAY_MISMATCH"));
    }

    @Test
    void refreshReadsTheProviderAndReleasesWaitingTransfersWhenTheAccountTurnsReady() {
        stored(false, "stripe");
        when(gateway.supportsSimulation()).thenReturn(false);
        when(gateway.retrieveAccount("acct_1")).thenReturn(remote(true, true));

        assertThat(service.refresh().status()).isEqualTo("ACTIVE");
        verify(transferService).dispatchSeller(company);
    }

    @Test
    void refreshWithoutAccountIs404AndFakeAccountsKeepTheirState() {
        when(accounts.findById(company)).thenReturn(Optional.empty());
        assertThatThrownBy(service::refresh).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.getCode()).isEqualTo("CONNECT_ACCOUNT_NOT_FOUND"));
        stored(true, "stripe");
        when(gateway.supportsSimulation()).thenReturn(true);
        service.refresh();
        verify(gateway, never()).retrieveAccount(anyString());
    }

    @Test
    void refreshOfAnAlreadyReadyAccountDoesNotDispatchAgain() {
        stored(true, "stripe");
        when(gateway.retrieveAccount("acct_1")).thenReturn(remote(true, true));
        service.refresh();
        verify(transferService, never()).dispatchSeller(any());
    }

    @Test
    void simulateCompletesOnboardingOnlyOnTheFakeGateway() {
        when(gateway.supportsSimulation()).thenReturn(false);
        assertThatThrownBy(service::simulate).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.getCode()).isEqualTo("BILLING_SIMULATION_DISABLED"));

        when(gateway.supportsSimulation()).thenReturn(true);
        when(gateway.name()).thenReturn("fake");
        when(accounts.findById(company)).thenReturn(Optional.empty());
        when(gateway.createConnectedAccount(any(), any(), anyString())).thenReturn(remote(false, false));
        when(gateway.createAccountLink(anyString(), anyString(), anyString())).thenReturn("u");
        // first call creates the account (findById is empty only until onboarding stored it)
        SellerAccount created = new SellerAccount();
        created.setCompanyId(company);
        created.setGateway("fake");
        created.setAccountId("acct_1");
        when(accounts.findById(company)).thenReturn(Optional.empty(), Optional.of(created));

        ConnectViews.AccountStatus s = service.simulate();
        assertThat(s.status()).isEqualTo("ACTIVE");
        assertThat(s.simulation()).isTrue();
        verify(transferService).dispatchSeller(company);
    }

    @Test
    void accountUpdatedEventsUpdateKnownAccountsAndIgnoreUnknownOnes() {
        SellerAccount a = stored(false, "stripe");
        when(accounts.findByAccountId("acct_1")).thenReturn(Optional.of(a));
        service.onAccountUpdated("acct_1", true, true, true, true, List.of(), null);
        assertThat(a.ready()).isTrue();
        verify(transferService).dispatchSeller(company);

        when(accounts.findByAccountId("acct_x")).thenReturn(Optional.empty());
        service.onAccountUpdated("acct_x", true, true, true, true, null, null);
        service.onAccountUpdated("acct_1", true, true, true, true, List.of(), null); // already ready
        verify(transferService).dispatchSeller(company);
    }
}
