package com.marianciuc.nexifly.billing.payment;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RefundRepository extends JpaRepository<Refund, UUID> {

    List<Refund> findByModeOrderByCreatedAtDesc(String mode);

    List<Refund> findByOrderId(UUID orderId);

    Optional<Refund> findFirstByStripeRefundId(String stripeRefundId);

    Optional<Refund> findByNumber(String number);

    long countByModeAndStatus(String mode, String status);
}
