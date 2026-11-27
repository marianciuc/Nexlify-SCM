package com.marianciuc.nexifly.inventory.catalog;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MasterProductRepository extends JpaRepository<MasterProduct, UUID> {

    List<MasterProduct> findByStatusIn(Collection<MasterProductStatus> statuses);

    List<MasterProduct> findByGtin(String gtin);

    Optional<MasterProduct> findFirstByGtinAndStatusIn(String gtin, Collection<MasterProductStatus> statuses);

    long countByStatusIn(Collection<MasterProductStatus> statuses);

    long countByCategoryIdAndStatusIn(String categoryId, Collection<MasterProductStatus> statuses);
}
