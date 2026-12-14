package com.marianciuc.nexifly.billing.subscription;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SubscriptionCheckoutRepository extends JpaRepository<SubscriptionCheckout, UUID> {

    Optional<SubscriptionCheckout> findFirstByCompanyIdOrderByCreatedAtDesc(UUID companyId);

    Optional<SubscriptionCheckout> findFirstByProviderSubscriptionId(String providerSubscriptionId);

    Optional<SubscriptionCheckout> findFirstBySessionId(String sessionId);

    List<SubscriptionCheckout> findByStatusAndExpiresAtBefore(String status, Instant before);
}
