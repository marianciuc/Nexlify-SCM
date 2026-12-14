package com.marianciuc.nexifly.billing.financing;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FinancingAgreementRepository extends JpaRepository<FinancingAgreement, UUID> {

    List<FinancingAgreement> findByBuyerCompanyIdOrderByCreatedAtDesc(UUID buyerCompanyId);

    List<FinancingAgreement> findBySellerCompanyIdOrderByCreatedAtDesc(UUID sellerCompanyId);

    Optional<FinancingAgreement> findByBuyerCompanyIdAndIdempotencyKey(UUID buyerCompanyId, String key);

    List<FinancingAgreement> findByStatusAndDueAtBefore(String status, Instant before);
}
