package com.marianciuc.nexifly.billing.payment;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderPaymentRepository extends JpaRepository<OrderPayment, UUID> {

    Optional<OrderPayment> findByBuyerCompanyIdAndIdempotencyKey(UUID buyerCompanyId, String idempotencyKey);

    Optional<OrderPayment> findFirstByStripeSessionId(String sessionId);

    Optional<OrderPayment> findFirstByStripePaymentIntentId(String paymentIntentId);

    List<OrderPayment> findByOrderIdAndStatusIn(UUID orderId, Collection<String> statuses);

    List<OrderPayment> findByOrderIdInOrderByCreatedAtDesc(Collection<UUID> orderIds);

    @Query("select p from OrderPayment p where p.status in ('PENDING','PROCESSING') and p.gateway <> 'none' and p.expiresAt < :now")
    List<OrderPayment> findExpired(@Param("now") Instant now);
}
