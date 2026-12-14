package com.marianciuc.nexifly.orders.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.marianciuc.nexifly.orders.domain.entity.CheckoutGroupEn;

public interface CheckoutGroupRepository extends JpaRepository<CheckoutGroupEn, UUID> {
    Optional<CheckoutGroupEn> findByBuyerCompanyIdAndIdempotencyKey(UUID buyerCompanyId, String idempotencyKey);
}
