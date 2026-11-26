package com.marianciuc.nexifly.inventory.catalog;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OfferRepository extends JpaRepository<Offer, UUID> {

    List<Offer> findByMasterProductIdIn(Collection<UUID> masterProductIds);

    List<Offer> findByMasterProductId(UUID masterProductId);

    List<Offer> findBySellerCompanyId(UUID sellerCompanyId);

    Page<Offer> findBySellerCompanyIdAndStatusNot(UUID sellerCompanyId, OfferStatus status, Pageable pageable);

    Optional<Offer> findByIdAndSellerCompanyId(UUID id, UUID sellerCompanyId);

    boolean existsBySellerCompanyIdAndSku(UUID sellerCompanyId, String sku);
}
