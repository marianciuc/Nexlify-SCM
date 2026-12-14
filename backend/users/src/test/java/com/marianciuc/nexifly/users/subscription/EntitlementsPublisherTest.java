package com.marianciuc.nexifly.users.subscription;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.plan.Entitlements;
import com.marianciuc.nexifly.commons.plan.Plan;
import com.marianciuc.nexifly.users.support.UserEvents;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** WS-0 F9: one failing row is logged and skipped, the other rows are still published (own transaction each). */
class EntitlementsPublisherTest {

    private final CompanySubscriptionRepository subscriptions = mock(CompanySubscriptionRepository.class);
    private final SubscriptionService service = mock(SubscriptionService.class);
    private final UserEvents events = mock(UserEvents.class);
    private final EntitlementsPublisher publisher = new EntitlementsPublisher(subscriptions, service, events,
            new TransactionTemplate(mock(PlatformTransactionManager.class)), true);

    private static CompanySubscription row(UUID company, long version) {
        CompanySubscription s = new CompanySubscription();
        s.setCompanyId(company);
        s.setPlan(Plan.START);
        s.setModules(Set.of());
        s.setVersion(version);
        s.setPublishedVersion(0);
        return s;
    }

    @Test
    void failingRow_isSkipped_andTheOthersArePublished() {
        UUID bad = UUID.randomUUID();
        UUID good = UUID.randomUUID();
        CompanySubscription badRow = row(bad, 2);
        CompanySubscription goodRow = row(good, 1);
        when(subscriptions.findUnpublished()).thenReturn(List.of(badRow, goodRow));
        when(service.entitlements(badRow)).thenThrow(new IllegalStateException("nexlify.plans.plans has no entry"));
        when(service.entitlements(goodRow)).thenReturn(Entitlements.startDefaults());
        when(subscriptions.markPublished(good, 1)).thenReturn(1);

        publisher.publishPending();

        verify(events).entitlementsChanged(eq(good), eq(1L), any());
        verify(subscriptions).markPublished(good, 1);
        verify(subscriptions, never()).markPublished(eq(bad), anyLong());
    }

    @Test
    void disabled_scheduleDoesNothing() {
        new EntitlementsPublisher(subscriptions, service, events,
                new TransactionTemplate(mock(PlatformTransactionManager.class)), false).scheduled();

        verify(subscriptions, never()).findUnpublished();
    }
}
