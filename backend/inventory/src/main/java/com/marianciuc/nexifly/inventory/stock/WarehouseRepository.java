package com.marianciuc.nexifly.inventory.stock;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface WarehouseRepository extends JpaRepository<Warehouse, UUID> {

    List<Warehouse> findByOwnerCompanyIdOrderByCodeAsc(UUID ownerCompanyId);

    List<Warehouse> findByOwnerCompanyIdAndActiveTrue(UUID ownerCompanyId);

    Optional<Warehouse> findByOwnerCompanyIdAndCode(UUID ownerCompanyId, String code);

    boolean existsByOwnerCompanyIdAndCode(UUID ownerCompanyId, String code);

    long countByOwnerCompanyId(UUID ownerCompanyId);

    List<Warehouse> findByIdIn(Collection<UUID> ids);
}
