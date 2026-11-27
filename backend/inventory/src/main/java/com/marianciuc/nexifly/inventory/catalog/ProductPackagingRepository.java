package com.marianciuc.nexifly.inventory.catalog;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductPackagingRepository extends JpaRepository<ProductPackaging, UUID> {

    List<ProductPackaging> findByMasterProductId(UUID masterProductId);

    List<ProductPackaging> findByMasterProductIdIn(Collection<UUID> masterProductIds);
}
