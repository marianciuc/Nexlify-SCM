package com.marianciuc.nexifly.inventory.trade;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface TradeLineFactRepository extends JpaRepository<TradeLineFact, UUID> {

    List<TradeLineFact> findByOrderLineId(UUID orderLineId);
}
