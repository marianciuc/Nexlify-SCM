package com.marianciuc.nexifly.orders.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.marianciuc.nexifly.orders.domain.entity.OrderInvoiceEn;

public interface OrderInvoiceRepository extends JpaRepository<OrderInvoiceEn, UUID> {
    List<OrderInvoiceEn> findByOrderIdOrderByKindAsc(UUID orderId);

    /** One query for a whole list page (GET /orders, no N+1). */
    List<OrderInvoiceEn> findByOrderIdInOrderByKindAsc(java.util.Collection<UUID> orderIds);
}
