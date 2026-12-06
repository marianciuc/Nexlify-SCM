package com.marianciuc.nexifly.inventory.location;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ZoneRepository extends JpaRepository<WarehouseZone, UUID> {

    List<WarehouseZone> findByWarehouseIdOrderByCodeAsc(UUID warehouseId);

    Optional<WarehouseZone> findByWarehouseIdAndCode(UUID warehouseId, String code);
}
