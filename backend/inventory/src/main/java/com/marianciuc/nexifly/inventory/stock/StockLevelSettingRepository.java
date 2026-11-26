package com.marianciuc.nexifly.inventory.stock;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface StockLevelSettingRepository extends JpaRepository<StockLevelSetting, UUID> {

    Optional<StockLevelSetting> findByOfferIdAndWarehouseId(UUID offerId, UUID warehouseId);

    List<StockLevelSetting> findByWarehouseIdIn(Collection<UUID> warehouseIds);
}
