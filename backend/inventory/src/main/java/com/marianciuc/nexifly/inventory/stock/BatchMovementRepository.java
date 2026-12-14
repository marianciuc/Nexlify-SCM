package com.marianciuc.nexifly.inventory.stock;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface BatchMovementRepository extends JpaRepository<BatchMovement, UUID> {

    List<BatchMovement> findByBatchIdOrderByAtAsc(UUID batchId);

    List<BatchMovement> findByBatchIdInOrderByAtAsc(Collection<UUID> batchIds);

    List<BatchMovement> findByOrderId(UUID orderId);

    List<BatchMovement> findByDocumentNoOrderByAtAsc(String documentNo);
}
