package com.marianciuc.nexifly.users.subscription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.plan.Plan;
import com.marianciuc.nexifly.commons.plan.PlanErrors;
import com.marianciuc.nexifly.commons.plan.PlanModule;
import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import com.marianciuc.nexifly.users.support.AuditLog;
import com.marianciuc.nexifly.users.support.UserEvents;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/** WS-8: paying for plans: checkout through billing, the 402 guard on PUT, activation / cancellation reported by billing. */
class SubscriptionPaymentTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");

    private final CompanySubscriptionRepository subscriptions = mock(CompanySubscriptionRepository.class);
    private final CompanySubscriptionHistoryRepository history = mock(CompanySubscriptionHistoryRepository.class);
    private final BillingCheckoutClient billing = mock(BillingCheckoutClient.class);
    private final EntityManager em = mock(EntityManager.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final InventoryUsageClient inventory = mock(InventoryUsageClient.class);
    private final SubscriptionService service = new SubscriptionService(subscriptions, history, SubscriptionServiceTest.PLANS,
            mock(UserEvents.class), mock(AuditLog.class), Clock.fixed(NOW, ZoneOffset.UTC));

    SubscriptionPaymentTest() {
        service.setTransactionManager(mock(org.springframework.transaction.PlatformTransactionManager.class));
        service.setUsers(users);
        service.setInventory(inventory);
        service.setTransport(mock(TransportUsageClient.class));
        service.setSellerDeliveries(mock(SellerDeliveryClient.class));
        service.setBilling(billing);
        ReflectionTestUtils.setField(service, "em", em);
        when(subscriptions.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    private static CompanySubscription subscription(Plan plan, PlanModule... modules) {
        CompanySubscription s = new CompanySubscription();
        s.setCompanyId(COMPANY);
        s.setPlan(plan);
        s.setModules(SubscriptionService.codes(Set.of(modules)));
        s.setChangedAt(NOW);
        s.setVersion(1);
        s.setPublishedVersion(1);
        return s;
    }

    private void paymentRequired(boolean on) {
        service.setPaymentProps(new SubscriptionPaymentProperties(on, "http://billing"));
    }

    // ---------------------------------------------------------------------------------------------- checkout

    @Test
    void checkoutAsksBillingForThePlanPriceFromTheCatalogue() {
        when(subscriptions.findById(COMPANY)).thenReturn(Optional.of(subscription(Plan.START, PlanModule.MARKET)));
        when(billing.create(any())).thenReturn(new BillingCheckoutClient.Created("co-1", "https://pay", "129.00", false));

        SubscriptionDtos.CheckoutResponse r = service.checkout(COMPANY, Plan.MAGAZYN_PRO, null, "a@b.pl", UUID.randomUUID());

        assertThat(r.checkoutId()).isEqualTo("co-1");
        assertThat(r.url()).isEqualTo("https://pay");
        org.mockito.ArgumentCaptor<BillingCheckoutClient.Request> req = org.mockito.ArgumentCaptor.forClass(BillingCheckoutClient.Request.class);
        verify(billing).create(req.capture());
        assertThat(req.getValue().amountPln()).isEqualTo("129.00");
        assertThat(req.getValue().plan()).isEqualTo("MAGAZYN_PRO");
        assertThat(req.getValue().modules()).containsExactly("MARKET");
        verify(subscriptions, never()).save(any());
    }

    @Test
    void checkoutOfAFreeChangeIsRefusedAndNothingIsRequested() {
        when(subscriptions.findById(COMPANY)).thenReturn(Optional.of(subscription(Plan.MAGAZYN_PRO)));
        assertThatThrownBy(() -> service.checkout(COMPANY, Plan.MAGAZYN, Set.of(), "a@b.pl", null))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(SubscriptionService.PLAN_PAYMENT_NOT_REQUIRED));
        verify(billing, never()).create(any());
    }

    @Test
    void checkoutRejectsUnknownPlanAndUnavailableModule() {
        SubscriptionService partial = new SubscriptionService(subscriptions, history,
                new PlanProperties(java.util.Map.of(Plan.START, new PlanProperties.PlanDef(0, 1, 1, 50, Set.of())),
                        SubscriptionServiceTest.PLANS.modules()), mock(UserEvents.class), mock(AuditLog.class), Clock.fixed(NOW, ZoneOffset.UTC));
        assertThatThrownBy(() -> partial.checkout(COMPANY, Plan.MAGAZYN, Set.of(), "a@b.pl", null))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(SubscriptionService.PLAN_NOT_AVAILABLE));
        when(subscriptions.findById(COMPANY)).thenReturn(Optional.of(subscription(Plan.START)));
        assertThatThrownBy(() -> service.checkout(COMPANY, Plan.MAGAZYN, Set.of(PlanModule.TRANSPORT), "a@b.pl", null))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(PlanErrors.MODULE_NOT_AVAILABLE));
        verify(billing, never()).create(any());
    }

    // ---------------------------------------------------------------------------------------------- PUT guard

    @Test
    void putUpgradeAnswers402WhenPaymentIsRequiredAndStillWorksWhenOff() {
        when(subscriptions.findById(COMPANY)).thenReturn(Optional.of(subscription(Plan.START)));
        paymentRequired(true);
        assertThatThrownBy(() -> service.changeAndView(COMPANY, Plan.MAGAZYN_PRO, null, false))
                .isInstanceOfSatisfying(DomainException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(SubscriptionService.PLAN_PAYMENT_REQUIRED);
                    assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
                });
        verify(subscriptions, never()).findForUpdate(any());
    }

    @Test
    void putDowngradeAndPlatformOverrideAreNotGuarded() {
        when(subscriptions.findById(COMPANY)).thenReturn(Optional.of(subscription(Plan.MAGAZYN_PRO)));
        when(subscriptions.findForUpdate(COMPANY)).thenReturn(Optional.of(subscription(Plan.MAGAZYN_PRO)));
        paymentRequired(true);
        service.changeAndView(COMPANY, Plan.MAGAZYN_PRO, null, false); // same plan: no 402, no-op
        when(subscriptions.findById(COMPANY)).thenReturn(Optional.of(subscription(Plan.START)));
        when(subscriptions.findForUpdate(COMPANY)).thenReturn(Optional.of(subscription(Plan.START)));
        service.changeAndView(COMPANY, Plan.MAGAZYN_PRO, null, true); // platform admin override
        paymentRequired(false);
        service.changeAndView(COMPANY, Plan.MAGAZYN_PRO, null, false);
    }

    // ---------------------------------------------------------------------------------------------- activation from billing

    @Test
    void activateAndCancelNeedAnExistingCompany() {
        when(em.find(Company.class, COMPANY)).thenReturn(null);
        assertThatThrownBy(() -> service.activatePaid(COMPANY, Plan.MAGAZYN, Set.of())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.cancelPaid(COMPANY)).isInstanceOf(NotFoundException.class);
        verify(subscriptions, never()).save(any());
    }

    @Test
    void activatePaidChangesThePlanAndCancelPaidFallsBackToStart() {
        when(em.find(Company.class, COMPANY)).thenReturn(mock(Company.class));
        when(subscriptions.findForUpdate(COMPANY)).thenReturn(Optional.of(subscription(Plan.START)));
        when(subscriptions.save(any())).thenAnswer(i -> i.getArgument(0));
        service.activatePaid(COMPANY, Plan.MAGAZYN, Set.of(PlanModule.MARKET));
        verify(subscriptions).save(any());

        when(subscriptions.findById(COMPANY)).thenReturn(Optional.of(subscription(Plan.MAGAZYN)));
        when(subscriptions.findForUpdate(COMPANY)).thenReturn(Optional.of(subscription(Plan.MAGAZYN)));
        when(users.countByCompanyIdAndStatusIn(any(), any())).thenReturn(0L);
        when(inventory.warehouses(COMPANY)).thenReturn(1);
        assertThat(service.cancelPaid(COMPANY).applied()).isTrue();
    }

    @Test
    void cancelPaidReportsAGuardRefusalInsteadOfThrowing() {
        when(em.find(Company.class, COMPANY)).thenReturn(mock(Company.class));
        when(subscriptions.findById(COMPANY)).thenReturn(Optional.of(subscription(Plan.MAGAZYN)));
        when(subscriptions.findForUpdate(COMPANY)).thenReturn(Optional.of(subscription(Plan.MAGAZYN)));
        when(users.countByCompanyIdAndStatusIn(any(), any())).thenReturn(5L);
        SubscriptionDtos.CancelOutcome o = service.cancelPaid(COMPANY);
        assertThat(o.applied()).isFalse();
        assertThat(o.reason()).isEqualTo(PlanErrors.PLAN_DOWNGRADE_BLOCKED);
    }

    @Test
    void internalControllerDelegatesToTheService() {
        SubscriptionService svc = mock(SubscriptionService.class);
        when(svc.cancelPaid(COMPANY)).thenReturn(new SubscriptionDtos.CancelOutcome(true, null));
        InternalSubscriptionController c = new InternalSubscriptionController(svc);
        assertThat(c.activate(COMPANY, new InternalSubscriptionController.Paid(Plan.MAGAZYN, List.of(PlanModule.MARKET), "ref"))
                .getStatusCode().value()).isEqualTo(204);
        verify(svc).activatePaid(COMPANY, Plan.MAGAZYN, Set.of(PlanModule.MARKET));
        assertThat(c.activate(COMPANY, new InternalSubscriptionController.Paid(Plan.START, null, null)).getStatusCode().value()).isEqualTo(204);
        verify(svc).activatePaid(COMPANY, Plan.START, null);
        assertThat(c.cancel(COMPANY, null).applied()).isTrue();
    }
}
