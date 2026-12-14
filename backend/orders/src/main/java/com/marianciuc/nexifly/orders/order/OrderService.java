package com.marianciuc.nexifly.orders.order;

import java.time.Clock;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantGuard;
import com.marianciuc.nexifly.orders.domain.OrderErrors;
import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderShipmentEn;
import com.marianciuc.nexifly.orders.repository.DisputeRepository;
import com.marianciuc.nexifly.orders.repository.OrderRepository;
import com.marianciuc.nexifly.orders.repository.OrderShipmentRepository;
import com.marianciuc.nexifly.orders.saga.OrderSagaOrchestrator;
import com.marianciuc.nexifly.orders.web.Views;

/**
 * Buyer and seller order use cases. IDOR (T-ORD-08): the buyer projection is served to the buyer company (or a
 * platform role), the seller projection to the seller company; any other caller gets 404.
 */
@Service
public class OrderService {

    /** Platform roles that may read every order (note 03 §5.1 "Заказ: просмотр"). */
    public static final Set<String> PLATFORM_READERS = Set.of("PLATFORM_MODERATOR", "FINANCE_OFFICER",
            "LOGISTICS_PLANNER", "LOGISTICS_OPERATOR", "PLATFORM_ADMIN");
    private static final Set<OrderStatus> CANCELLABLE = EnumSet.of(OrderStatus.DRAFT, OrderStatus.SUBMITTED,
            OrderStatus.RESERVED, OrderStatus.AWAITING_PAYMENT, OrderStatus.PAYMENT_FAILED, OrderStatus.PAID,
            OrderStatus.IN_PROCESSING);

    private final OrderRepository orders;
    private final OrderShipmentRepository shipments;
    private final DisputeRepository disputes;
    private final OrderSagaOrchestrator saga;
    private final OrderViewMapper views;
    private final TenantGuard guard;
    private final Clock clock;

    public OrderService(OrderRepository orders, OrderShipmentRepository shipments, DisputeRepository disputes,
                        OrderSagaOrchestrator saga, OrderViewMapper views, TenantGuard guard, Clock clock) {
        this.clock = clock;
        this.orders = orders;
        this.shipments = shipments;
        this.disputes = disputes;
        this.saga = saga;
        this.views = views;
        this.guard = guard;
    }

    /** Bounds of GET /orders from the request parameters (defaults relative to the {@link Clock}). */
    public OrderListQuery listQuery(Integer page, Integer size, String status, LocalDate from, LocalDate to) {
        return OrderListQuery.of(page, size, status, from, to, clock);
    }

    @Transactional(readOnly = true)
    public List<Views.PurchaseOrder> buyerOrders(CurrentUser user, OrderListQuery q) {
        List<OrderEn> page = user.companyId() == null && isPlatform(user)
                ? orders.pageForPlatform(q.statuses(), q.from(), q.to(), q.pageable())
                : orders.pageForBuyer(user.companyId(), q.statuses(), q.from(), q.to(), q.pageable());
        return views.purchaseAll(page);
    }

    @Transactional(readOnly = true)
    public List<Views.SalesOrder> sellerOrders(CurrentUser user, OrderListQuery q) {
        return views.salesAll(orders.pageForSeller(user.companyId(), q.statuses(), q.from(), q.to(), q.pageable()));
    }

    @Transactional(readOnly = true)
    public Views.PurchaseOrder buyerOrder(CurrentUser user, UUID orderId) {
        return views.purchase(asBuyerOrPlatform(user, orderId));
    }

    @Transactional(readOnly = true)
    public Views.SalesOrder sellerOrder(UUID orderId) {
        return views.sales(asSeller(orderId));
    }

    /** Buyer cancel (T16/T17), 409 ORDER_INVALID_TRANSITION after pick-up. */
    @Transactional
    public Views.PurchaseOrder cancelByBuyer(CurrentUser user, UUID orderId, String reason) {
        OrderEn o = guard.requireOwned(orders.findById(orderId), OrderEn::getBuyerCompanyId);
        cancel(o, reason == null ? "other" : reason, null, user, "BUYER", o.getPlacedBy());
        return views.purchase(o);
    }

    /** Seller cancel before pick-up (DLG-208). */
    @Transactional
    public void cancelBySeller(CurrentUser user, UUID orderId, String reason, String message) {
        OrderEn o = guard.requireOwned(orders.findById(orderId), OrderEn::getSellerCompanyId);
        cancel(o, reason == null ? "other" : reason, message, user, "SELLER", o.getSellerName());
    }

    /** T12: buyer confirms receipt. */
    @Transactional
    public Views.PurchaseOrder confirmReceipt(CurrentUser user, UUID orderId) {
        OrderEn o = guard.requireOwned(orders.findById(orderId), OrderEn::getBuyerCompanyId);
        if (o.getStatus() == OrderStatus.DELIVERED
                && disputes.findByOrderId(o.getId()).map(d -> d.isOpen()).orElse(false)) {
            throw OrderErrors.conflict(OrderErrors.ORDER_INVALID_TRANSITION, "Order has an open dispute");
        }
        saga.complete(o, by(user), o.getPlacedBy());
        return views.purchase(o);
    }

    // ------------------------------------------------------------------------------------ helpers

    private void cancel(OrderEn o, String reason, String message, CurrentUser user, String actor, String note) {
        if (!CANCELLABLE.contains(o.getStatus())) {
            throw OrderErrors.conflict(OrderErrors.ORDER_INVALID_TRANSITION,
                    "Order cannot be cancelled in status " + o.getStatus());
        }
        boolean pickedUp = shipments.findByOrderId(o.getId()).stream()
                .anyMatch(s -> OrderShipmentEn.PICKED_UP.equals(s.getStatus())
                        || OrderShipmentEn.DELIVERED.equals(s.getStatus()));
        if (pickedUp) {
            throw OrderErrors.conflict(OrderErrors.ORDER_INVALID_TRANSITION, "Goods already picked up");
        }
        saga.cancel(o, reason, message, by(user), actor, note, true);
    }

    OrderEn asBuyerOrPlatform(CurrentUser user, UUID orderId) {
        if (isPlatform(user)) {
            return orders.findById(orderId).orElseThrow(OrderErrors::orderNotFound);
        }
        return guard.requireOwned(orders.findById(orderId), OrderEn::getBuyerCompanyId);
    }

    OrderEn asSeller(UUID orderId) {
        return guard.requireOwned(orders.findById(orderId), OrderEn::getSellerCompanyId);
    }

    public static boolean isPlatform(CurrentUser user) {
        return user.roles().stream().anyMatch(PLATFORM_READERS::contains);
    }

    static String by(CurrentUser user) {
        return user.userId() == null ? "SYSTEM" : user.userId().toString();
    }
}
