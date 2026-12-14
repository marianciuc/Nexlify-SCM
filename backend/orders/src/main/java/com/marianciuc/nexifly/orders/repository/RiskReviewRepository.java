package com.marianciuc.nexifly.orders.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.marianciuc.nexifly.orders.domain.entity.RiskReviewEn;

public interface RiskReviewRepository extends JpaRepository<RiskReviewEn, UUID> {
    Optional<RiskReviewEn> findByOrderId(UUID orderId);

    List<RiskReviewEn> findAllByOrderByHeldAtDesc();
}
