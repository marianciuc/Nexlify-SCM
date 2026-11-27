package com.marianciuc.nexifly.orders.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.marianciuc.nexifly.orders.domain.entity.DisputeEn;

public interface DisputeRepository extends JpaRepository<DisputeEn, UUID> {
    Optional<DisputeEn> findByOrderId(UUID orderId);

    /** One query for a whole list page (GET /orders, no N+1). */
    List<DisputeEn> findByOrderIdIn(java.util.Collection<UUID> orderIds);

    Optional<DisputeEn> findByNumber(String number);

    List<DisputeEn> findAllByOrderByOpenedAtDesc();
}
