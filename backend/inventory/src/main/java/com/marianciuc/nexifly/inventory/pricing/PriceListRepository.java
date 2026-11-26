package com.marianciuc.nexifly.inventory.pricing;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PriceListRepository extends JpaRepository<PriceList, UUID> {

    List<PriceList> findBySellerCompanyIdOrderByCreatedAtAscIdAsc(UUID sellerCompanyId);

    Optional<PriceList> findByIdAndSellerCompanyId(UUID id, UUID sellerCompanyId);
}
