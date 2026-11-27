package com.marianciuc.nexifly.orders.saga;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;
import com.marianciuc.nexifly.orders.repository.OrderRepository;

/**
 * {@code CompanyBlocked} (users): orders of the blocked company, as buyer or seller, that are not paid yet are
 * cancelled through the saga (compensations included). Paid orders keep running. Kept in the saga package so the
 * company projection ({@code directory}) does not depend on the saga.
 */
@Component
public class BlockedCompanyOrders {

    private static final Set<OrderStatus> BEFORE_PAID = EnumSet.of(OrderStatus.DRAFT, OrderStatus.SUBMITTED,
            OrderStatus.RESERVED, OrderStatus.AWAITING_PAYMENT, OrderStatus.PAYMENT_FAILED);

    private final OrderRepository orders;
    private final OrderSagaOrchestrator saga;

    public BlockedCompanyOrders(OrderRepository orders, OrderSagaOrchestrator saga) {
        this.orders = orders;
        this.saga = saga;
    }

    public void cancelUnpaid(UUID companyId) {
        if (companyId == null) {
            return;
        }
        for (OrderEn o : orders.findByBuyerCompanyIdOrderByPlacedAtDesc(companyId)) cancelIfUnpaid(o);
        for (OrderEn o : orders.findBySellerCompanyIdOrderByPlacedAtDesc(companyId)) cancelIfUnpaid(o);
    }

    private void cancelIfUnpaid(OrderEn o) {
        if (BEFORE_PAID.contains(o.getStatus())) {
            saga.cancel(o, "COMPANY_BLOCKED", "Firma zablokowana", "SYSTEM", "SYSTEM", "Firma zablokowana", true);
        }
    }
}
