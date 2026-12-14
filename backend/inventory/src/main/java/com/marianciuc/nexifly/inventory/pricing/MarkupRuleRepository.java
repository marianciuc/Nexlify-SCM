package com.marianciuc.nexifly.inventory.pricing;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MarkupRuleRepository extends JpaRepository<MarkupRule, UUID> {

    List<MarkupRule> findBySellerCompanyIdOrderByCreatedAtAscIdAsc(UUID sellerCompanyId);

    Optional<MarkupRule> findByIdAndSellerCompanyId(UUID id, UUID sellerCompanyId);
}
