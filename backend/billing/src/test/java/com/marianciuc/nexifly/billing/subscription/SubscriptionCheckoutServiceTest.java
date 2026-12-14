package com.marianciuc.nexifly.billing.subscription;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.payment.gateway.PaymentGateway;
import com.marianciuc.nexifly.commons.error.DomainException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;

import static com.marianciuc.nexifly.billing.BillingFixtures.CLOCK;
import static com.marianciuc.nexifly.billing.BillingFixtures.login;
import static com.marianciuc.nexifly.billing.BillingFixtures.logout;
import static com.marianciuc.nexifly.billing.BillingFixtures.money;
import static com.marianciuc.nexifly.billing.BillingFixtures.props;
import static com.marianciuc.nexifly.billing.BillingFixtures.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SubscriptionCheckoutServiceTest {

    private final SubscriptionCheckoutRepository checkouts = mock(SubscriptionCheckoutRepository.class);
    private final PaymentGateway gateway = mock(PaymentGateway.class);
    private final UsersSubscriptionClient users = mock(UsersSubscriptionClient.class);
    private final SubscriptionCheckoutService service = new SubscriptionCheckoutService(checkouts, gateway, users, props(),
            CLOCK, mock(PlatformTransactionManager.class));
    private final UUID company = UUID.randomUUID();

    SubscriptionCheckoutServiceTest() {
        login(user(company, "COMPANY_ADMIN"));
        when(gateway.name()).thenReturn("stripe");
        when(checkouts.save(any(SubscriptionCheckout.class))).thenAnswer(i -> i.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        logout();
    }

    private SubscriptionCheckout checkout(String status) {
        SubscriptionCheckout c = new SubscriptionCheckout();
        c.setId(UUID.randomUUID());
        c.setCompanyId(company);
        c.setPlan("MAGAZYN_PRO");
        c.setModules("MARKET,TRANSPORT");
        c.setAmount(money("129"));
        c.setGateway("stripe");
        c.setStatus(status);
        c.setCreatedAt(Instant.parse("2026-03-18T10:00:00Z"));
        when(checkouts.findById(c.getId())).thenReturn(Optional.of(c));
        return c;
    }

    private SubscriptionViews.CreateCheckout request(String amount) {
        return new SubscriptionViews.CreateCheckout(company, "MAGAZYN_PRO", List.of("MARKET"), amount, "Magazyn Pro", "a@b.pl", UUID.randomUUID());
    }

    @Test
    void createStoresAPendingCheckoutAndTheProviderSession() {
        SubscriptionCheckout old = checkout(SubscriptionCheckout.PENDING);
        when(checkouts.findFirstByCompanyIdOrderByCreatedAtDesc(company)).thenReturn(Optional.of(old));
        when(gateway.createSubscriptionCheckout(any())).thenReturn(new PaymentGateway.SubscriptionSession("cs_1", "https://pay"));
        when(checkouts.findById(org.mockito.ArgumentMatchers.argThat(id -> !id.equals(old.getId())))).thenAnswer(i -> {
            ArgumentCaptor<SubscriptionCheckout> saved = ArgumentCaptor.forClass(SubscriptionCheckout.class);
            verify(checkouts).save(saved.capture());
            return Optional.of(saved.getValue());
        });

        SubscriptionViews.CheckoutView view = service.create(request("129.00"));

        assertThat(view.status()).isEqualTo("PENDING");
        assertThat(view.url()).isEqualTo("https://pay");
        assertThat(view.amount()).isEqualTo("129.00");
        assertThat(view.modules()).containsExactly("MARKET");
        assertThat(old.getStatus()).isEqualTo(SubscriptionCheckout.EXPIRED);
    }

    @Test
    void freePlansAndGatewayErrorsAreHandled() {
        assertThatThrownBy(() -> service.create(request("0.00"))).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.getCode()).isEqualTo("SUBSCRIPTION_CHECKOUT_CLOSED"));

        when(checkouts.findFirstByCompanyIdOrderByCreatedAtDesc(company)).thenReturn(Optional.empty());
        when(gateway.createSubscriptionCheckout(any())).thenThrow(new DomainException("PAYMENT_GATEWAY_ERROR",
                org.springframework.http.HttpStatus.BAD_GATEWAY, "x"));
        ArgumentCaptor<SubscriptionCheckout> saved = ArgumentCaptor.forClass(SubscriptionCheckout.class);
        when(checkouts.findById(any(UUID.class))).thenAnswer(i -> {
            verify(checkouts).save(saved.capture());
            return Optional.of(saved.getValue());
        });
        assertThatThrownBy(() -> service.create(request("49.00"))).isInstanceOf(DomainException.class);
        assertThat(saved.getValue().getStatus()).isEqualTo(SubscriptionCheckout.FAILED);
    }

    @Test
    void getIsScopedToTheCompany() {
        SubscriptionCheckout mine = checkout(SubscriptionCheckout.PENDING);
        assertThat(service.get(mine.getId()).id()).isEqualTo(mine.getId().toString());
        SubscriptionCheckout other = checkout(SubscriptionCheckout.PENDING);
        other.setCompanyId(UUID.randomUUID());
        assertThatThrownBy(() -> service.get(other.getId())).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.getCode()).isEqualTo("SUBSCRIPTION_CHECKOUT_NOT_FOUND"));
        when(checkouts.findFirstByCompanyIdOrderByCreatedAtDesc(company)).thenReturn(Optional.of(mine));
        assertThat(service.latest()).isNotNull();
        when(checkouts.findFirstByCompanyIdOrderByCreatedAtDesc(company)).thenReturn(Optional.empty());
        assertThat(service.latest()).isNull();
    }

    @Test
    void paymentActivatesThePlanThroughUsersAndIsIdempotent() {
        SubscriptionCheckout c = checkout(SubscriptionCheckout.PENDING);
        service.markPaid(c.getId(), "sub_1", Instant.parse("2026-04-18T10:00:00Z"));

        ArgumentCaptor<UsersSubscriptionClient.Activation> act = ArgumentCaptor.forClass(UsersSubscriptionClient.Activation.class);
        verify(users).activate(act.capture());
        assertThat(act.getValue().plan()).isEqualTo("MAGAZYN_PRO");
        assertThat(act.getValue().modules()).containsExactly("MARKET", "TRANSPORT");
        assertThat(c.getStatus()).isEqualTo(SubscriptionCheckout.ACTIVE);
        assertThat(c.getProviderSubscriptionId()).isEqualTo("sub_1");

        service.markPaid(c.getId(), "sub_1", Instant.parse("2026-05-18T10:00:00Z"));
        service.markPaid(c.getId(), "sub_1", null);
        verify(users).activate(any()); // once
        assertThat(c.getPeriodEnd()).isEqualTo(Instant.parse("2026-05-18T10:00:00Z"));
        service.markPaid(UUID.randomUUID(), "x", null); // unknown: ignored
    }

    @Test
    void aFailingUsersCallLeavesTheCheckoutPendingSoTheWebhookIsRetried() {
        SubscriptionCheckout c = checkout(SubscriptionCheckout.EXPIRED); // late confirmation still pays for the plan
        c.setModules("");
        doThrow(new DomainException("PAYMENT_GATEWAY_ERROR", org.springframework.http.HttpStatus.BAD_GATEWAY, "users"))
                .when(users).activate(any());
        assertThatThrownBy(() -> service.markPaid(c.getId(), null, null)).isInstanceOf(DomainException.class);
        assertThat(c.getStatus()).isEqualTo(SubscriptionCheckout.EXPIRED);
    }

    @Test
    void closeOnlyAffectsOpenCheckouts() {
        SubscriptionCheckout open = checkout(SubscriptionCheckout.PENDING);
        SubscriptionCheckout active = checkout(SubscriptionCheckout.ACTIVE);
        service.close(open.getId(), SubscriptionCheckout.FAILED, "CARD_DECLINED");
        service.close(active.getId(), SubscriptionCheckout.FAILED, "X");
        assertThat(open.getStatus()).isEqualTo("FAILED");
        assertThat(open.getFailureCode()).isEqualTo("CARD_DECLINED");
        assertThat(active.getStatus()).isEqualTo("ACTIVE");
    }

    @Test
    void renewalCycleKeepsThePlanAndMarksPastDue() {
        SubscriptionCheckout c = checkout(SubscriptionCheckout.ACTIVE);
        c.setProviderSubscriptionId("sub_1");
        when(checkouts.findFirstByProviderSubscriptionId("sub_1")).thenReturn(Optional.of(c));

        service.renewalFailed("sub_1", "RENEWAL_PAYMENT_FAILED");
        assertThat(c.getStatus()).isEqualTo("PAST_DUE");
        service.renewalFailed("sub_1", "AGAIN"); // not ACTIVE any more: unchanged
        assertThat(c.getFailureCode()).isEqualTo("RENEWAL_PAYMENT_FAILED");
        service.renewed("sub_1", Instant.parse("2026-06-01T00:00:00Z"));
        assertThat(c.getStatus()).isEqualTo("ACTIVE");
        assertThat(c.getFailureCode()).isNull();
        assertThat(c.getPeriodEnd()).isEqualTo(Instant.parse("2026-06-01T00:00:00Z"));
        service.renewed("sub_1", null);
        service.renewed("sub_unknown", null);
        verify(users, never()).cancel(any(), any());
    }

    @Test
    void cancellationAsksUsersForANormalDowngradeAndKeepsTheReasonWhenRefused() {
        SubscriptionCheckout c = checkout(SubscriptionCheckout.ACTIVE);
        when(checkouts.findFirstByProviderSubscriptionId("sub_1")).thenReturn(Optional.of(c));
        when(users.cancel(company, c.getId().toString())).thenReturn(new UsersSubscriptionClient.Outcome(false, "PLAN_DOWNGRADE_BLOCKED"));
        service.canceled("sub_1");
        assertThat(c.getStatus()).isEqualTo("CANCELED");
        assertThat(c.getFailureCode()).isEqualTo("PLAN_DOWNGRADE_BLOCKED");
        when(users.cancel(company, c.getId().toString())).thenReturn(new UsersSubscriptionClient.Outcome(true, null));
        service.canceled("sub_1");
        assertThat(c.getFailureCode()).isNull();
    }

    @Test
    void simulationExistsOnlyWithTheFakeGateway() {
        SubscriptionCheckout c = checkout(SubscriptionCheckout.PENDING);
        when(gateway.supportsSimulation()).thenReturn(false);
        assertThatThrownBy(() -> service.simulate(c.getId(), "success")).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.getCode()).isEqualTo("BILLING_SIMULATION_DISABLED"));

        when(gateway.supportsSimulation()).thenReturn(true);
        service.simulate(c.getId(), "success");
        assertThat(c.getStatus()).isEqualTo("ACTIVE");

        SubscriptionCheckout failed = checkout(SubscriptionCheckout.PENDING);
        service.simulate(failed.getId(), "failed");
        assertThat(failed.getStatus()).isEqualTo("FAILED");
        SubscriptionCheckout cancelled = checkout(SubscriptionCheckout.PENDING);
        assertThat(service.simulate(cancelled.getId(), "cancelled").status()).isEqualTo("EXPIRED");
    }

    @Test
    void staleCheckoutsExpireAndLookupsAnswer() {
        SubscriptionCheckout c = checkout(SubscriptionCheckout.PENDING);
        when(checkouts.findByStatusAndExpiresAtBefore(any(), any())).thenReturn(List.of(c));
        assertThat(service.expireStale()).isEqualTo(1);
        assertThat(c.getStatus()).isEqualTo("EXPIRED");
        when(checkouts.findFirstBySessionId("cs_1")).thenReturn(Optional.of(c));
        assertThat(service.knownSession("cs_1")).isTrue();
        assertThat(service.knownSession(null)).isFalse();
        when(checkouts.findFirstByProviderSubscriptionId("sub_1")).thenReturn(Optional.of(c));
        assertThat(service.knownSubscription("sub_1")).isTrue();
        assertThat(service.knownSubscription(null)).isFalse();
    }
}
