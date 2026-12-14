package com.marianciuc.nexifly.orders.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.marianciuc.nexifly.orders.domain.entity.OrderShipmentEn;

public interface OrderShipmentRepository extends JpaRepository<OrderShipmentEn, UUID> {
    List<OrderShipmentEn> findByOrderId(UUID orderId);

    /** One query for a whole list page (GET /orders, no N+1). */
    List<OrderShipmentEn> findByOrderIdIn(java.util.Collection<UUID> orderIds);
}
