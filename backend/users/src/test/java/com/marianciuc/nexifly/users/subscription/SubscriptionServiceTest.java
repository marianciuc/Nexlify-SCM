package com.marianciuc.nexifly.users.subscription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.plan.Entitlements;
import com.marianciuc.nexifly.commons.plan.Plan;
import com.marianciuc.nexifly.commons.plan.PlanErrors;
import com.marianciuc.nexifly.commons.plan.PlanFeature;
import com.marianciuc.nexifly.commons.plan.PlanModule;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import com.marianciuc.nexifly.users.subscription.PlanProperties.ModuleDef;
import com.marianciuc.nexifly.users.subscription.PlanProperties.PlanDef;
import com.marianciuc.nexifly.users.support.AuditLog;
import com.marianciuc.nexifly.users.support.UserEvents;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** WS-0: plan catalogue → entitlements, module availability, history + CompanyEntitlementsChanged (version + 1). */
class SubscriptionServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");

    static final PlanProperties PLANS = new PlanProperties(
            Map.of(Plan.START, new PlanDef(0, 1, 1, 50, Set.of()),
                    Plan.MAGAZYN, new PlanDef(49, 3, 3, null, Set.of()),
                    Plan.MAGAZYN_PRO, new PlanDef(129, null, 10, null,
                            Set.of(PlanFeature.FORECAST, PlanFeature.BIN_LOCATIONS, PlanFeature.API))),
            Map.of(PlanModule.MARKET, new ModuleDef(true, "COMMISSION", null),
                    PlanModule.TRANSPORT, new ModuleDef(false, "PER_VEHICLE", null),
                    PlanModule.COURIERS, new ModuleDef(false, "PER_LABEL", null),
                    PlanModule.DEFERRED_PAYMENT, new ModuleDef(false, "PARTNER_FEE", null)));

    private final CompanySubscriptionRepository subscriptions = mock(CompanySubscriptionRepository.class);
    private final CompanySubscriptionHistoryRepository history = mock(CompanySubscriptionHistoryRepository.class);
    private final UserEvents events = mock(UserEvents.class);
    private final AuditLog audit = mock(AuditLog.class);
    private final SubscriptionService service = new SubscriptionService(subscriptions, history, PLANS, events, audit,
            Clock.fixed(NOW, ZoneOffset.UTC));
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final InventoryUsageClient inventory = mock(InventoryUsageClient.class);

    {
        service.setTransactionManager(mock(org.springframework.transaction.PlatformTransactionManager.class));
        service.setUsers(users);
        service.setInventory(inventory);
        service.setTransport(mock(TransportUsageClient.class));
        service.setSellerDeliveries(mock(SellerDeliveryClient.class));
    }

    private static CompanySubscription subscription(Plan plan, long version, PlanModule... modules) {
        CompanySubscription s = new CompanySubscription();
        s.setCompanyId(COMPANY);
        s.setPlan(plan);
        s.setModules(SubscriptionService.codes(Set.of(modules)));
        s.setChangedAt(NOW.minusSeconds(3600));
        s.setVersion(version);
        s.setPublishedVersion(version);
        return s;
    }

    @Test
    void entitlements_noRow_returnsStartDefaults() {
        when(subscriptions.findById(COMPANY)).thenReturn(Optional.empty());

        assertThat(service.entitlements(COMPANY)).isEqualTo(Entitlements.startDefaults());
        assertThat(service.marketEnabled(COMPANY)).isFalse();
    }

    @Test
    void entitlements_magazynPro_hasThreeFeaturesAndNullWarehouses() {
        when(subscriptions.findById(COMPANY))
                .thenReturn(Optional.of(subscription(Plan.MAGAZYN_PRO, 1, PlanModule.MARKET)));

        Entitlements e = service.entitlements(COMPANY);

        assertThat(e.plan()).isEqualTo(Plan.MAGAZYN_PRO);
        assertThat(e.features()).containsExactlyInAnyOrder(PlanFeature.FORECAST, PlanFeature.BIN_LOCATIONS,
                PlanFeature.API);
        assertThat(e.maxWarehouses()).isNull();
        assertThat(e.maxUsers()).isEqualTo(10);
        assertThat(e.maxDocumentsPerMonth()).isNull();
        assertThat(e.modules()).containsExactly(PlanModule.MARKET);
        assertThat(service.marketEnabled(COMPANY)).isTrue();
    }

    @Test
    void change_unavailableModule_throwsModuleNotAvailable() {
        when(subscriptions.findForUpdate(COMPANY)).thenReturn(Optional.of(subscription(Plan.MAGAZYN, 1)));

        assertThatThrownBy(() -> service.change(COMPANY, Plan.MAGAZYN,
                Set.of(PlanModule.MARKET, PlanModule.TRANSPORT), false))
                .isInstanceOfSatisfying(ConflictException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo(PlanErrors.MODULE_NOT_AVAILABLE));
        verify(subscriptions, never()).save(any());
        verify(history, never()).save(any());
        verify(events, never()).entitlementsChanged(any(), anyLong(), any());
    }

    @Test
    void change_downgradeBlockedByUsers_carriesLimitMaxCurrent_andInventoryIsNotAskedForUnlimited() {
        when(subscriptions.findForUpdate(COMPANY)).thenReturn(Optional.of(subscription(Plan.MAGAZYN, 2)));
        when(users.countByCompanyIdAndStatusIn(eq(COMPANY), any())).thenReturn(2L);

        assertThatThrownBy(() -> service.change(COMPANY, Plan.START, Set.of(), false))
                .isInstanceOfSatisfying(ConflictException.class, ex -> {
                    assertThat(ex.getCode()).isEqualTo(PlanErrors.PLAN_DOWNGRADE_BLOCKED);
                    assertThat(ex.getProperties()).containsEntry("limit", "USERS").containsEntry("max", 1)
                            .containsEntry("current", 2L);
                });
        verify(subscriptions, never()).save(any());
    }

    @Test
    void change_toUnlimitedWarehouses_doesNotCallInventory() {
        when(subscriptions.findForUpdate(COMPANY)).thenReturn(Optional.of(subscription(Plan.MAGAZYN, 2)));
        when(subscriptions.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.change(COMPANY, Plan.MAGAZYN_PRO, Set.of(), false);

        verify(inventory, never()).warehouses(any());
    }

    @Test
    void change_writesHistoryAndEventWithIncrementedVersion() {
        when(subscriptions.findForUpdate(COMPANY))
                .thenReturn(Optional.of(subscription(Plan.MAGAZYN_PRO, 3, PlanModule.MARKET)));
        when(subscriptions.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(audit.actorName()).thenReturn("Jan Admin");

        CompanySubscription saved = service.change(COMPANY, Plan.MAGAZYN, Set.of(), false);

        // read-modify-write of version only under the row lock (concurrent changes must not share a version)
        verify(subscriptions).findForUpdate(COMPANY);

        assertThat(saved.getPlan()).isEqualTo(Plan.MAGAZYN);
        assertThat(saved.getModules()).isEmpty();
        assertThat(saved.getVersion()).isEqualTo(4);
        assertThat(saved.getPublishedVersion()).isEqualTo(4);
        assertThat(saved.getChangedAt()).isEqualTo(NOW);
        assertThat(saved.getChangedBy()).isEqualTo("Jan Admin");

        ArgumentCaptor<CompanySubscriptionHistory> row = ArgumentCaptor.forClass(CompanySubscriptionHistory.class);
        verify(history).save(row.capture());
        assertThat(row.getValue().getCompanyId()).isEqualTo(COMPANY);
        assertThat(row.getValue().getFromPlan()).isEqualTo(Plan.MAGAZYN_PRO);
        assertThat(row.getValue().getToPlan()).isEqualTo(Plan.MAGAZYN);
        assertThat(row.getValue().getFromModules()).containsExactly("MARKET");
        assertThat(row.getValue().getToModules()).isEmpty();
        assertThat(row.getValue().getChangedAt()).isEqualTo(NOW);
        assertThat(row.getValue().getChangedBy()).isEqualTo("Jan Admin");

        ArgumentCaptor<Entitlements> e = ArgumentCaptor.forClass(Entitlements.class);
        verify(events).entitlementsChanged(eq(COMPANY), eq(4L), e.capture());
        assertThat(e.getValue()).isEqualTo(new Entitlements(Plan.MAGAZYN, Set.of(), Set.of(), 3, 3, null));
    }
    @Test
    void change_samePlanAndModules_isNoOp() {
        CompanySubscription current = subscription(Plan.MAGAZYN, 5, PlanModule.MARKET);
        when(subscriptions.findForUpdate(COMPANY)).thenReturn(Optional.of(current));

        CompanySubscription result = service.change(COMPANY, Plan.MAGAZYN, Set.of(PlanModule.MARKET), false);

        assertThat(result.getVersion()).isEqualTo(5);
        assertThat(result.getChangedAt()).isEqualTo(NOW.minusSeconds(3600));
        verify(subscriptions, never()).save(any());
        verify(history, never()).save(any());
        verify(events, never()).entitlementsChanged(any(), anyLong(), any());
    }

    @Test
    void change_nullModules_keepsCurrentModules() {
        when(subscriptions.findForUpdate(COMPANY))
                .thenReturn(Optional.of(subscription(Plan.START, 2, PlanModule.MARKET)));
        when(subscriptions.save(any())).thenAnswer(inv -> inv.getArgument(0));

        CompanySubscription saved = service.change(COMPANY, Plan.MAGAZYN, null, false);

        assertThat(saved.getPlan()).isEqualTo(Plan.MAGAZYN);
        assertThat(saved.getModules()).containsExactly("MARKET");
        assertThat(saved.getVersion()).isEqualTo(3);
    }

    @Test
    void change_nullModules_samePlan_isNoOp() {
        when(subscriptions.findForUpdate(COMPANY))
                .thenReturn(Optional.of(subscription(Plan.START, 2, PlanModule.MARKET)));

        assertThat(service.change(COMPANY, Plan.START, null, false).getVersion()).isEqualTo(2);
        verify(subscriptions, never()).save(any());
        verify(events, never()).entitlementsChanged(any(), anyLong(), any());
    }

    @Test
    void change_planMissingFromCatalogue_is409PlanNotAvailable() {
        SubscriptionService partial = new SubscriptionService(subscriptions, history,
                new PlanProperties(Map.of(Plan.START, new PlanDef(0, 1, 1, 50, Set.of())), PLANS.modules()), events,
                audit, Clock.fixed(NOW, ZoneOffset.UTC));
        partial.setTransactionManager(mock(org.springframework.transaction.PlatformTransactionManager.class));
        partial.setUsers(users);
        partial.setInventory(inventory);

        assertThatThrownBy(() -> partial.change(COMPANY, Plan.MAGAZYN_PRO, Set.of(), false))
                .isInstanceOfSatisfying(ConflictException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo(SubscriptionService.PLAN_NOT_AVAILABLE));
        verify(subscriptions, never()).save(any());
    }
}
