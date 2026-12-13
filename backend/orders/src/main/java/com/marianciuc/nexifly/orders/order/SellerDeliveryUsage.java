package com.marianciuc.nexifly.orders.order;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.entity.DeliveryModes;
import com.marianciuc.nexifly.orders.repository.OrderRepository;

/**
 * Seller-carried orders ({@code delivery_mode = SELLER}) a company has accepted and not yet delivered (WS-6). Invoices
 * are issued at reservation and logistic gets {@code CreateShipments} only after payment, so between the two the order
 * has no shipment anywhere: the TRANSPORT switch-off guard in users asks here, otherwise the seller could switch the
 * module off and logistic would move an order billed as seller-carried to the platform fleet.
 */
@Service
public class SellerDeliveryUsage {

    /** From checkout until the goods arrive; DISPUTED is past the delivery attempts. */
    static final Set<OrderStatus> OPEN = EnumSet.of(OrderStatus.SUBMITTED, OrderStatus.RESERVED,
            OrderStatus.AWAITING_PAYMENT, OrderStatus.PAYMENT_FAILED, OrderStatus.PAID, OrderStatus.IN_PROCESSING,
            OrderStatus.SHIPPED);

    public record Usage(long openSellerDeliveries) {
    }

    private final OrderRepository orders;

    public SellerDeliveryUsage(OrderRepository orders) {
        this.orders = orders;
    }

    @Transactional(readOnly = true)
    public Usage of(UUID sellerCompanyId) {
        return new Usage(orders.countBySellerCompanyIdAndDeliveryModeAndStatusIn(sellerCompanyId, DeliveryModes.SELLER,
                OPEN));
    }
}
