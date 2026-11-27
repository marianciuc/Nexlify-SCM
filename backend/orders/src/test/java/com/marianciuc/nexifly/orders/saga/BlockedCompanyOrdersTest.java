package com.marianciuc.nexifly.orders.saga;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;
import com.marianciuc.nexifly.orders.repository.OrderRepository;

/** Note 08 §8 {@code CompanyBlocked}: unpaid orders of the company (buyer or seller side) are cancelled by T16. */
class BlockedCompanyOrdersTest {

    static final Instant NOW = Instant.parse("2026-11-27T10:00:00Z");

    final OrderRepository orders = mock(OrderRepository.class);
    final OrderSagaOrchestrator saga = mock(OrderSagaOrchestrator.class);
    final BlockedCompanyOrders blocked = new BlockedCompanyOrders(orders, saga);

    @Test
    @DisplayName("every status before PAID is cancelled with COMPANY_BLOCKED, paid ones keep running")
    void cancelsOnlyUnpaidOrdersOnBothSides() {
        UUID company = UUID.randomUUID();
        List<OrderEn> asBuyer = List.of(SagaTestOrders.order(OrderStatus.DRAFT, NOW),
                SagaTestOrders.order(OrderStatus.SUBMITTED, NOW), SagaTestOrders.order(OrderStatus.RESERVED, NOW),
                SagaTestOrders.order(OrderStatus.IN_PROCESSING, NOW));
        List<OrderEn> asSeller = List.of(SagaTestOrders.order(OrderStatus.AWAITING_PAYMENT, NOW),
                SagaTestOrders.order(OrderStatus.PAYMENT_FAILED, NOW), SagaTestOrders.order(OrderStatus.PAID, NOW),
                SagaTestOrders.order(OrderStatus.COMPLETED, NOW));
        when(orders.findByBuyerCompanyIdOrderByPlacedAtDesc(company)).thenReturn(asBuyer);
        when(orders.findBySellerCompanyIdOrderByPlacedAtDesc(company)).thenReturn(asSeller);

        blocked.cancelUnpaid(company);

        for (OrderEn o : List.of(asBuyer.get(0), asBuyer.get(1), asBuyer.get(2), asSeller.get(0), asSeller.get(1))) {
            verify(saga).cancel(o, "COMPANY_BLOCKED", "Firma zablokowana", "SYSTEM", "SYSTEM", "Firma zablokowana",
                    true);
        }
        for (OrderEn o : List.of(asBuyer.get(3), asSeller.get(2), asSeller.get(3))) {
            verify(saga, never()).cancel(eq(o), anyString(), anyString(), anyString(), anyString(), anyString(),
                    anyBoolean());
        }
    }

    @Test
    void nullCompanyIsIgnored() {
        blocked.cancelUnpaid(null);
        verifyNoInteractions(orders, saga);
        verify(saga, never()).cancel(any(), any(), any(), any(), any(), any(), anyBoolean());
    }
}
