package com.marianciuc.nexifly.inventory.fulfilment;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FulfilmentLineRepository extends JpaRepository<FulfilmentLine, UUID> {

    List<FulfilmentLine> findByFulfilmentOrderIdOrderBySeqAsc(UUID fulfilmentOrderId);

    List<FulfilmentLine> findByFulfilmentOrderIdIn(Collection<UUID> fulfilmentOrderIds);
}
