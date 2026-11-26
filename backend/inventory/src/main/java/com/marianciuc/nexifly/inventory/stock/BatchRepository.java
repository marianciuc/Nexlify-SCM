package com.marianciuc.nexifly.inventory.stock;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface BatchRepository extends JpaRepository<Batch, UUID> {

    List<Batch> findBySellerCompanyId(UUID sellerCompanyId);

    List<Batch> findByOfferIdIn(Collection<UUID> offerIds);

    List<Batch> findByOfferId(UUID offerId);

    List<Batch> findByOfferIdAndWarehouseId(UUID offerId, UUID warehouseId);

    List<Batch> findByWarehouseIdIn(Collection<UUID> warehouseIds);

    /**
     * Pessimistic lock of every batch of the offers in one statement, ordered by id so that concurrent
     * reservations always lock rows in the same order (no deadlocks, vault 09 §4).
     */
    @Query(value = "SELECT * FROM batches WHERE offer_id IN (:offerIds) ORDER BY id FOR UPDATE", nativeQuery = true)
    List<Batch> lockByOfferIds(Collection<UUID> offerIds);

    @Query(value = "SELECT * FROM batches WHERE id IN (:ids) ORDER BY id FOR UPDATE", nativeQuery = true)
    List<Batch> lockByIds(Collection<UUID> ids);
}
