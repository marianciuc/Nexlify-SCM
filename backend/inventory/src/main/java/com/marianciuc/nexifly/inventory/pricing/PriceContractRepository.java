package com.marianciuc.nexifly.inventory.pricing;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PriceContractRepository extends JpaRepository<PriceContract, UUID> {

    List<PriceContract> findBySellerCompanyIdOrderByCreatedAtDescIdAsc(UUID sellerCompanyId);

    List<PriceContract> findByBuyerCompanyIdOrderByValidFromDescIdAsc(UUID buyerCompanyId);

    Optional<PriceContract> findByIdAndSellerCompanyId(UUID id, UUID sellerCompanyId);
}
