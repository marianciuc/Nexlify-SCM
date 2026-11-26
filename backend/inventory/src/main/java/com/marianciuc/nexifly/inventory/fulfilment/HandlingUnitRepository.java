package com.marianciuc.nexifly.inventory.fulfilment;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface HandlingUnitRepository extends JpaRepository<HandlingUnit, String> {

    List<HandlingUnit> findByFulfilmentOrderIdOrderByCreatedAtAsc(UUID fulfilmentOrderId);

    List<HandlingUnit> findByFulfilmentOrderIdIn(Collection<UUID> fulfilmentOrderIds);
}
