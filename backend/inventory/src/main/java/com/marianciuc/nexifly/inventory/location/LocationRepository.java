package com.marianciuc.nexifly.inventory.location;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LocationRepository extends JpaRepository<WarehouseLocation, UUID> {

    List<WarehouseLocation> findByWarehouseIdOrderByCodeAsc(UUID warehouseId);

    Optional<WarehouseLocation> findByWarehouseIdAndCode(UUID warehouseId, String code);

    Optional<WarehouseLocation> findByWarehouseIdAndIsDefaultTrue(UUID warehouseId);
}
